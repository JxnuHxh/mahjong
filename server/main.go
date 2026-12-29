package main

import (
	"encoding/json"
	"flag"
	"fmt"
	"log"
	"math/rand/v2"
	"net/http"
	"net/url"
	"slices"
	"sync"
	"time"

	"github.com/gorilla/websocket"
)

type command struct {
	move
	Room string `json:"room"`
	Rev  int    `json:"rev"`
}

type room struct {
	id    string
	seats [4]*client
	ready [4]bool
	game  *game
	rev   int
}

type client struct {
	conn *websocket.Conn
	out  chan []byte
	room *room
	seat int
}

// 只在修改房间和生成快照时持锁，网络写入由每条连接各自处理。
type lobby struct {
	mu    sync.Mutex
	rooms map[string]*room
}

type snapshot struct {
	Room   string  `json:"room"`
	Rev    int     `json:"rev"`
	Seat   int     `json:"seat"`
	Online [4]bool `json:"online"`
	Ready  [4]bool `json:"ready"`
	Game   *game   `json:"game"`
	Left   int     `json:"left"`
	Counts [4]int  `json:"counts"`
	Hand   []int   `json:"hand"`
	Moves  []move  `json:"moves"`
}

func (c *client) send(v any) {
	data, err := json.Marshal(v)
	if err != nil {
		log.Print(err)
		return
	}
	select {
	case c.out <- data:
	default:
		c.conn.Close()
	}
}

// 不公开谁正在考虑碰杠，暗杠在本局结束前只给本人看牌面。
func (g *game) view(seat int) game {
	v := *g
	if v.Claim && v.Turn != seat {
		v.Turn = -1
	}
	for i, p := range g.Players {
		if i == seat || g.Result != nil {
			continue
		}
		v.Players[i].Melds = slices.Clone(p.Melds)
		for j, m := range p.Melds {
			if m.Type == "anGang" {
				v.Players[i].Melds[j].Tile = -1
			}
		}
	}
	return v
}

func (r *room) broadcast() {
	r.rev++
	s := snapshot{Room: r.id, Rev: r.rev, Ready: r.ready}
	for i, c := range r.seats {
		s.Online[i] = c != nil
		if r.game != nil {
			s.Counts[i] = len(r.game.Players[i].Hand)
		}
	}
	for i, c := range r.seats {
		if c == nil {
			continue
		}
		s.Seat = i
		if r.game != nil {
			view := r.game.view(i)
			s.Game = &view
			s.Left = len(r.game.Wall)
			s.Hand = r.game.Players[i].Hand
			s.Moves = r.game.moves(i)
		}
		c.send(s)
	}
}

func (l *lobby) act(c *client, cmd command) string {
	l.mu.Lock()
	defer l.mu.Unlock()
	r := c.room
	if r == nil {
		switch cmd.Type {
		case "create":
			if len(l.rooms) >= 1000 {
				return "房间已满，请稍后再试"
			}
			for {
				id := fmt.Sprint(100000 + rand.IntN(900000))
				if l.rooms[id] == nil {
					r = &room{id: id}
					l.rooms[id] = r
					break
				}
			}
		case "join":
			r = l.rooms[cmd.Room]
			if r == nil {
				return "房间不存在"
			}
		default:
			return "请先进入房间"
		}
		i := slices.Index(r.seats[:], nil)
		if i < 0 {
			return "房间已满"
		}
		r.seats[i], c.room, c.seat = c, r, i
		if !slices.Contains(r.seats[:], nil) {
			r.game = newGame()
		}
	} else if cmd.Type == "ready" && r.game != nil && r.game.Result != nil {
		if r.ready[c.seat] {
			return "已准备"
		}
		r.ready[c.seat] = true
		if !slices.Contains(r.ready[:], false) {
			r.ready = [4]bool{}
			r.game = newGame()
		}
	} else if r.game == nil || cmd.Rev != r.rev || !r.game.play(c.seat, cmd.move) {
		return "当前不能这样操作"
	}
	r.broadcast()
	return ""
}

func (l *lobby) leave(c *client) {
	l.mu.Lock()
	defer l.mu.Unlock()
	close(c.out)
	if r := c.room; r != nil {
		r.seats[c.seat] = nil
		if r.seats == [4]*client{} {
			delete(l.rooms, r.id)
		} else {
			r.game = nil
			r.ready = [4]bool{}
			r.broadcast()
		}
	}
}

func (c *client) writeLoop() {
	defer c.conn.Close()
	ticker := time.NewTicker(25 * time.Second)
	defer ticker.Stop()
	for {
		kind := websocket.TextMessage
		var data []byte
		select {
		case b, ok := <-c.out:
			if !ok {
				return
			}
			data = b
		case <-ticker.C:
			kind = websocket.PingMessage
		}
		c.conn.SetWriteDeadline(time.Now().Add(5 * time.Second))
		if c.conn.WriteMessage(kind, data) != nil {
			return
		}
	}
}

// 允许同主机不同预览端口、Creator 本地预览和不带 Origin 的原生客户端。
func previewOrigin(r *http.Request) bool {
	origin := r.Header.Get("Origin")
	if origin == "" {
		return true
	}
	u, err := url.Parse(origin)
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") {
		return false
	}
	host := u.Hostname()
	return host == "localhost" || host == "127.0.0.1" || host == "::1" || host == (&url.URL{Host: r.Host}).Hostname()
}

func (l *lobby) serve(w http.ResponseWriter, r *http.Request) {
	up := websocket.Upgrader{CheckOrigin: previewOrigin, HandshakeTimeout: 5 * time.Second}
	conn, err := up.Upgrade(w, r, nil)
	if err != nil {
		return
	}
	c := &client{conn: conn, out: make(chan []byte, 16)}
	defer conn.Close()
	defer l.leave(c)
	go c.writeLoop()
	conn.SetReadLimit(1024)
	conn.SetReadDeadline(time.Now().Add(time.Minute))
	conn.SetPongHandler(func(string) error { return conn.SetReadDeadline(time.Now().Add(time.Minute)) })
	for {
		var cmd command
		if conn.ReadJSON(&cmd) != nil {
			return
		}
		if msg := l.act(c, cmd); msg != "" {
			c.send(map[string]string{"error": msg})
		}
	}
}

func main() {
	addr := flag.String("addr", "127.0.0.1:18080", "HTTP 和 WebSocket 监听地址")
	flag.Parse()
	l := &lobby{rooms: make(map[string]*room)}
	mux := http.NewServeMux()
	mux.HandleFunc("GET /ws", l.serve)
	mux.HandleFunc("GET /health", func(w http.ResponseWriter, _ *http.Request) { fmt.Fprintln(w, "ok") })
	log.Printf("红中赖子麻将 %s", *addr)
	s := http.Server{Addr: *addr, Handler: mux, ReadHeaderTimeout: 5 * time.Second, IdleTimeout: time.Minute}
	log.Fatal(s.ListenAndServe())
}
