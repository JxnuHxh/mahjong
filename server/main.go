package main

import (
	secure "crypto/rand"
	"encoding/hex"
	"encoding/json"
	"flag"
	"fmt"
	"log"
	"math/rand/v2"
	"net/http"
	"net/url"
	"slices"
	"strings"
	"sync"
	"sync/atomic"
	"time"
	"unicode"
	"unicode/utf8"

	"github.com/gorilla/websocket"
)

const turnLimit = time.Minute
const fillInterval = 3 * time.Second

type command struct {
	Type  string `json:"type"`
	Text  string `json:"text"`
	Tile  *int   `json:"tile"` // 0 是一万，不能用作缺省值
	Room  string `json:"room"`
	Token string `json:"token"`
	Rev   int    `json:"rev"`
}

type chatMessage struct {
	Type string `json:"type"`
	Seat int    `json:"seat"`
	Text string `json:"text"`
}

type room struct {
	id       string
	roundID  string
	logSeq   int
	quick    bool
	bots     [4]bool
	seats    [4]*client
	tokens   [4]string
	lastChat [4]time.Time
	history  []chatMessage
	ready    [4]bool
	game     *game
	rev      int
	endRev   int
	timer    *time.Timer
	deadline time.Time
}

type client struct {
	conn    *websocket.Conn
	cause   atomic.Pointer[string]
	out     chan []byte
	voice   chan []byte
	voiceAt time.Time
	room    *room
	seat    int
}

// 只在修改房间和生成快照时持锁，网络写入由每条连接各自处理。
type lobby struct {
	mu    sync.Mutex
	rooms map[string]*room
}

type snapshot struct {
	Room         string        `json:"room"`
	RoundID      string        `json:"roundId"`
	Quick        bool          `json:"quick,omitempty"`
	Bots         [4]bool       `json:"bots"`
	FillMS       int64         `json:"fillMs,omitempty"`
	Token        string        `json:"token,omitempty"`
	History      []chatMessage `json:"history,omitempty"`
	Rev          int           `json:"rev"`
	Seat         int           `json:"seat"`
	Online       [4]bool       `json:"online"`
	Ready        [4]bool       `json:"ready"`
	Game         *game         `json:"game"`
	Left         int           `json:"left"`
	Counts       [4]int        `json:"counts"`
	Hand         []int         `json:"hand"`
	Waits        []int         `json:"waits,omitempty"`
	DiscardWaits map[int][]int `json:"discardWaits,omitempty"`
	Moves        []move        `json:"moves"`
	TurnMS       int64         `json:"turnMs,omitempty"`
	Auto         bool          `json:"auto,omitempty"`
	Voice        bool          `json:"voice,omitempty"`
}

func (r *room) playing() bool {
	return r.game != nil && r.game.Result == nil
}

// AI 只占座位，不创建虚拟连接。对局期间掉线的真人仍保留原座。
func (r *room) openSeat() int {
	for i, c := range r.seats {
		if c == nil && !r.bots[i] {
			return i
		}
	}
	return -1
}

// 结算后只等仍在桌上的玩家。缺人时回房等待，满员时再发牌。
func (r *room) nextRound() {
	for i, c := range r.seats {
		if c != nil && !r.ready[i] {
			return
		}
	}
	r.ready = [4]bool{}
	r.history = nil
	r.game = nil
	if r.seats != [4]*client{} {
		r.beginRound()
	}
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
		c.stop("queue_full")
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

// 每桌只用一个计时器，依次负责等候补位、AI 行牌或真人超时。
func (l *lobby) broadcast(r *room, automatic bool) {
	if r.timer != nil {
		r.timer.Stop()
		r.timer = nil
	}
	r.rev++
	if !r.playing() && r.seats == [4]*client{} {
		r.logf("close")
		delete(l.rooms, r.id)
		return
	}
	if r.game == nil && r.openSeat() < 0 {
		r.game = newGame()
		r.logDeal()
	}
	switch {
	case r.playing():
		r.endRev = 0
		delay := turnLimit
		if r.bots[r.game.Turn] {
			// 给落牌和报牌留出时间，碰杠选择稍快一些。
			if r.game.Claim {
				delay = time.Duration(1000+rand.IntN(301)) * time.Millisecond
			} else {
				delay = time.Duration(1600+rand.IntN(401)) * time.Millisecond
			}
		}
		r.deadline = time.Now().Add(delay)
	case r.quick && r.game == nil:
		// 真人加入、离开都沿用原补位时间。
		if r.deadline.IsZero() {
			r.deadline = time.Now().Add(fillInterval)
		}
	default:
		r.deadline = time.Time{}
		if r.game != nil && r.endRev == 0 {
			r.endRev = r.rev
		}
	}
	if !r.deadline.IsZero() {
		rev := r.rev
		r.timer = time.AfterFunc(time.Until(r.deadline), func() {
			l.mu.Lock()
			defer l.mu.Unlock()
			l.expire(r, rev)
		})
	}
	r.notify(automatic, nil)
}

// 离线和重连只同步座位状态，不能推进牌局版本或刷新倒计时。
func (r *room) notify(automatic bool, resumed *client) {
	s := snapshot{Room: r.id, RoundID: r.roundID, Quick: r.quick, Bots: r.bots, Rev: r.rev, Ready: r.ready, Auto: automatic}
	ms := max(1, (time.Until(r.deadline) + time.Millisecond - 1).Milliseconds())
	if r.quick && r.game == nil {
		s.FillMS = ms
	}
	humans := 0
	for i, c := range r.seats {
		s.Online[i] = c != nil || r.bots[i]
		if !r.bots[i] {
			humans++
		} else if r.game != nil && r.game.Result != nil {
			s.Ready[i] = true
		}
		if r.game != nil {
			s.Counts[i] = len(r.game.Players[i].Hand)
		}
	}
	for i, c := range r.seats {
		if c == nil {
			continue
		}
		s.Seat = i
		s.Voice = c.voice != nil && r.playing() && humans > 1
		s.History = nil
		if c == resumed {
			s.History = r.history
		}
		// 最后一席到齐时连接可能中断，等候快照先给本人回桌凭证。
		if r.playing() || r.quick && r.game == nil {
			s.Token = r.tokens[i]
		}
		if r.game != nil {
			view := r.game.view(i)
			// 快速场的碰杠响应者已隐藏，时限也不能暴露是 AI 还是真人。
			s.TurnMS = 0
			if r.playing() && (!r.quick || view.Turn >= 0) {
				s.TurnMS = ms
			}
			s.Game = &view
			s.Left = len(r.game.Wall)
			s.Hand = r.game.Players[i].Hand
			s.Waits, s.DiscardWaits = r.game.waits(i)
			s.Moves = r.game.moves(i)
		}
		c.send(s)
	}
}

// Stop 不能撤回已在等待锁的回调。用版本号保证它不会替下一位玩家操作。
func (l *lobby) expire(r *room, rev int) bool {
	if r.timer == nil || r.rev != rev || time.Now().Before(r.deadline) {
		return false
	}
	g := r.game
	if g == nil {
		i := r.openSeat()
		if !r.quick || i < 0 {
			return false
		}
		r.bots[i] = true
		r.tokens[i] = ""
		r.deadline = time.Time{}
		r.logf("fill seat=%s source=ai", wind[i])
		l.broadcast(r, false)
		return true
	}
	bot := r.bots[g.Turn]
	source := "timeout"
	m := move{Type: "pass"}
	if bot {
		source = "ai"
		m = g.botMove()
	} else if !g.Claim {
		hand := g.Players[g.Turn].Hand
		m = move{"discard", hand[rand.IntN(len(hand))]}
	}
	if !r.play(g.Turn, m, source) {
		return false
	}
	l.broadcast(r, !bot)
	return true
}

func (l *lobby) act(c *client, cmd command) (failure string) {
	l.mu.Lock()
	defer l.mu.Unlock()
	r := c.room
	defer func() {
		if failure != "" {
			r.logReject(c, cmd, failure)
		}
	}()
	if r == nil {
		switch cmd.Type {
		case "resume":
			r = l.rooms[cmd.Room]
			// 最后一位真人可能在收到房号前就已经开局。
			if cmd.Room == "" && cmd.Token != "" {
				for _, candidate := range l.rooms {
					if candidate.quick && slices.Contains(candidate.tokens[:], cmd.Token) {
						r = candidate
						break
					}
				}
			}
			if r == nil || !r.playing() || cmd.Token == "" {
				return "原牌局已结束或座位已失效"
			}
			i := slices.Index(r.tokens[:], cmd.Token)
			if i < 0 {
				return "原牌局已结束或座位已失效"
			}
			// 旧连接的心跳可能尚未超时，换线时只保留一条有效连接。
			old := r.seats[i]
			if old != nil && old.conn != nil {
				old.conn.Close()
			}
			r.seats[i], c.room, c.seat = c, r, i
			r.logf("resume seat=%s replaced=%t", wind[i], old != nil)
			r.notify(false, c)
			return ""
		case "quick", "create":
			if cmd.Type == "quick" {
				if cmd.Token != "" {
					if key, err := hex.DecodeString(cmd.Token); err != nil || len(key) != 16 {
						return "匹配凭证无效"
					}
				}
				for _, candidate := range l.rooms {
					if cmd.Token != "" && slices.Contains(candidate.tokens[:], cmd.Token) {
						r = candidate // 拒绝记录归原桌，与遍历到的候选桌无关。
						return "请勿重复匹配"
					}
					if candidate.quick && candidate.game == nil && (r == nil || candidate.deadline.Before(r.deadline)) {
						r = candidate
					}
				}
				if r != nil {
					break
				}
			}
			if len(l.rooms) >= 1000 {
				return "房间已满，请稍后再试"
			}
			for {
				id := fmt.Sprint(100000 + rand.IntN(900000))
				if l.rooms[id] == nil {
					r = &room{id: id, quick: cmd.Type == "quick"}
					r.beginRound()
					l.rooms[id] = r
					break
				}
			}
		case "join":
			r = l.rooms[cmd.Room]
			if r == nil || r.quick {
				return "房间不存在"
			}
		default:
			return "请先进入房间"
		}
		i := r.openSeat()
		if i < 0 {
			return "房间已满"
		}
		if r.playing() {
			return "本局仍在进行，离线座位已保留"
		}
		if r.game != nil {
			return "上一局正在结算，请稍后加入"
		}
		if r.quick && cmd.Token != "" {
			r.tokens[i] = cmd.Token
		} else {
			var key [16]byte
			if _, err := secure.Read(key[:]); err != nil {
				return "暂时无法入座"
			}
			r.tokens[i] = hex.EncodeToString(key[:])
		}
		r.lastChat[i] = time.Time{}
		r.seats[i], c.room, c.seat = c, r, i
		r.logf("join seat=%s", wind[i])
	} else if r.seats[c.seat] != c {
		return "连接已被替换"
	} else if cmd.Type == "cancel" && r.quick {
		// 与开局共用同一把锁，客户端收到确认后再离开。
		if r.game != nil {
			return "牌局已经开始，请从桌内暂离"
		}
		r.seats[c.seat], r.tokens[c.seat], c.room = nil, "", nil
		r.logf("cancel seat=%s", wind[c.seat])
		c.send(map[string]string{"type": "canceled", "room": r.id})
	} else if r.game == nil {
		return "请等待四人入座"
	} else if cmd.Type == "chat" {
		msg := strings.TrimSpace(cmd.Text)
		if msg == "" || utf8.RuneCountInString(msg) > 60 || strings.IndexFunc(msg, unicode.IsControl) >= 0 {
			return "请输入 1 至 60 字的单行消息"
		}
		if time.Since(r.lastChat[c.seat]) < time.Second {
			return "消息发得太快，请稍后再试"
		}
		r.lastChat[c.seat] = time.Now()
		event := chatMessage{Type: "chat", Seat: c.seat, Text: msg}
		r.history = append(r.history, event)
		if len(r.history) > 200 {
			r.history = r.history[1:]
		}
		for _, peer := range r.seats {
			if peer != nil {
				peer.send(event)
			}
		}
		return "" // 聊天不改变行牌版本。
	} else if cmd.Type == "ready" {
		// 四人可以同时根据同一个结算快照准备。
		if r.game.Result == nil || cmd.Rev < r.endRev || cmd.Rev > r.rev {
			return "准备消息已过期"
		}
		if r.ready[c.seat] {
			return "已准备"
		}
		r.ready[c.seat] = true
		r.logf("ready seat=%s", wind[c.seat])
		r.nextRound()
	} else {
		if l.expire(r, r.rev) {
			return "本次操作已超时"
		}
		m := move{Type: cmd.Type}
		if cmd.Tile != nil {
			m.Tile = *cmd.Tile
		} else if cmd.Type != "pass" && cmd.Type != "hu" {
			return "缺少牌值"
		}
		if cmd.Rev != r.rev || !r.play(c.seat, m, "player") {
			return "当前不能这样操作"
		}
	}
	l.broadcast(r, false)
	return ""
}

func (l *lobby) leave(c *client) {
	l.mu.Lock()
	defer l.mu.Unlock()
	close(c.out)
	r := c.room
	reason := "closed"
	if cause := c.cause.Load(); cause != nil {
		reason = *cause
	}
	if r == nil && reason != "closed" {
		r.logf("disconnect seat=- reason=%s", reason)
	}
	if r == nil || r.seats[c.seat] != c {
		return
	}
	r.seats[c.seat] = nil
	if r.playing() {
		r.logf("disconnect seat=%s reason=%s", wind[c.seat], reason)
		r.notify(false, nil)
		return
	}
	r.logf("leave seat=%s reason=%s", wind[c.seat], reason)
	r.tokens[c.seat] = ""
	r.lastChat[c.seat] = time.Time{}
	r.ready[c.seat] = false
	if r.game != nil {
		r.nextRound()
	}
	l.broadcast(r, false)
}

// AMR-WB 23.85 kbps，每 20ms 一帧。座号只由服务端补上，不入历史、不回送。
func (l *lobby) relayVoice(c *client, frame []byte) {
	if c.voice == nil || len(frame) != 61 || frame[0] != 0x44 {
		return
	}
	l.mu.Lock()
	defer l.mu.Unlock()
	r := c.room
	if r == nil || r.seats[c.seat] != c || !r.playing() {
		return
	}
	now := time.Now()
	if c.voiceAt.Sub(now) >= 200*time.Millisecond {
		return
	}
	if c.voiceAt.Before(now) {
		c.voiceAt = now
	}
	c.voiceAt = c.voiceAt.Add(20 * time.Millisecond)
	packet := append([]byte{byte(c.seat)}, frame...)
	for _, peer := range r.seats {
		if peer == nil || peer == c {
			continue
		}
		// 慢连接丢语音帧，不能挤占牌局消息队列。
		select {
		case peer.voice <- packet:
		default:
		}
	}
}

// 读写协程会先后感知断线，只保留第一个原因，由 leave 在房间锁内记录。
func (c *client) stop(reason string) {
	if c.cause.CompareAndSwap(nil, &reason) {
		c.conn.Close()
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
		case data = <-c.voice:
			kind = websocket.BinaryMessage
		case <-ticker.C:
			kind = websocket.PingMessage
		}
		c.conn.SetWriteDeadline(time.Now().Add(5 * time.Second))
		if err := c.conn.WriteMessage(kind, data); err != nil {
			c.stop(networkReason("write", err))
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
		log.Print("event=reject request=upgrade reason=handshake_failed")
		return
	}
	c := &client{conn: conn, out: make(chan []byte, 16)}
	if r.TLS != nil {
		c.voice = make(chan []byte, 9)
	}
	defer conn.Close()
	defer l.leave(c)
	go c.writeLoop()
	conn.SetReadLimit(1024)
	conn.SetReadDeadline(time.Now().Add(time.Minute))
	conn.SetPongHandler(func(string) error { return conn.SetReadDeadline(time.Now().Add(time.Minute)) })
	for {
		kind, data, err := conn.ReadMessage()
		if err != nil {
			c.stop(networkReason("read", err))
			return
		}
		if kind == websocket.BinaryMessage {
			l.relayVoice(c, data)
			continue
		}
		var cmd command
		if json.Unmarshal(data, &cmd) != nil {
			c.stop("invalid_json")
			return
		}
		if msg := l.act(c, cmd); msg != "" {
			c.send(map[string]string{"error": msg, "request": cmd.Type})
		}
	}
}

func main() {
	log.SetFlags(log.LstdFlags | log.Lmicroseconds)
	addr := flag.String("addr", "127.0.0.1:18080", "HTTP 和 WebSocket 监听地址")
	cert := flag.String("cert", "", "TLS 证书链文件")
	key := flag.String("key", "", "TLS 私钥文件")
	flag.Parse()
	l := &lobby{rooms: make(map[string]*room)}
	mux := http.NewServeMux()
	mux.HandleFunc("GET /ws", l.serve)
	mux.HandleFunc("GET /health", func(w http.ResponseWriter, _ *http.Request) { fmt.Fprintln(w, "ok") })
	log.Printf("广东麻将 %s", *addr)
	s := http.Server{Addr: *addr, Handler: mux, ReadHeaderTimeout: 5 * time.Second, IdleTimeout: time.Minute}
	if *cert != "" || *key != "" {
		log.Fatal(s.ListenAndServeTLS(*cert, *key))
	}
	log.Fatal(s.ListenAndServe())
}
