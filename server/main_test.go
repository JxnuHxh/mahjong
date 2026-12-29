package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"slices"
	"strings"
	"testing"
	"time"

	"github.com/gorilla/websocket"
)

func TestRoom(t *testing.T) {
	l := &lobby{rooms: make(map[string]*room)}
	t.Cleanup(func() {
		l.mu.Lock()
		defer l.mu.Unlock()
		for _, r := range l.rooms {
			if r.timer != nil {
				r.timer.Stop()
			}
		}
	})
	s := httptest.NewServer(http.HandlerFunc(l.serve))
	defer s.Close()
	var clients []*websocket.Conn
	var views [4]snapshot
	send := func(i int, msg any) {
		t.Helper()
		if err := clients[i].WriteJSON(msg); err != nil {
			t.Fatal(err)
		}
	}
	read := func(i int) []byte {
		t.Helper()
		clients[i].SetReadDeadline(time.Now().Add(3 * time.Second))
		_, b, err := clients[i].ReadMessage()
		if err != nil {
			t.Fatal(err)
		}
		return b
	}
	update := func(n int) {
		t.Helper()
		for i := range n {
			b := read(i)
			var v snapshot
			if err := json.Unmarshal(b, &v); err != nil || v.Seat != i || v.Room == "" {
				t.Fatalf("坏快照 %s", b)
			}
			if v.Game != nil && v.Game.Result == nil &&
				(strings.Count(string(b), `"hand":`) != 1 || strings.Contains(string(b), `"wall":`)) {
				t.Fatal("泄露其他玩家手牌或牌墙")
			}
			views[i] = v
		}
	}
	for i := range 5 {
		conn, _, err := websocket.DefaultDialer.Dial("ws"+strings.TrimPrefix(s.URL, "http"), nil)
		if err != nil {
			t.Fatal(err)
		}
		defer conn.Close()
		clients = append(clients, conn)
		if i == 0 {
			send(i, map[string]string{"type": "create"})
		} else {
			send(i, map[string]string{"type": "join", "room": views[0].Room})
		}
		if i == 4 {
			if !strings.Contains(string(read(4)), "房间已满") {
				t.Fatal("第五人不应入座")
			}
		} else {
			update(i + 1)
		}
	}
	for i, v := range views {
		if v.Left != 59 || v.Game == nil || len(v.Hand) != v.Counts[i] || (len(v.Moves) > 0) != (i == 0) {
			t.Fatal("开局手牌或操作错误")
		}
	}
	for _, i := range []int{1, 0} {
		send(i, map[string]any{"type": "discard", "tile": views[i].Hand[0], "rev": views[i].Rev + i - 1})
		if !strings.Contains(string(read(i)), "error") {
			t.Fatal("应拒绝越权或过期操作")
		}
	}
	for steps := 0; views[0].Game.Result == nil; steps++ {
		if steps >= 120 {
			t.Fatal("无法流局")
		}
		i := 0
		for i < 4 && len(views[i].Moves) == 0 {
			i++
		}
		if i == 4 {
			t.Fatal("没有可操作的座位")
		}
		v := views[i]
		m := v.Moves[0] // 碰杠窗口选择过，摸牌后打出第一张可弃牌。
		send(i, command{Type: m.Type, Tile: &m.Tile, Rev: v.Rev})
		update(4)
	}
	endRev := views[0].Rev
	send(0, map[string]any{"type": "ready", "rev": endRev - 1})
	if !strings.Contains(string(read(0)), "error") {
		t.Fatal("不接受结算前的准备消息")
	}
	for i := range 4 {
		send(i, map[string]any{"type": "ready", "rev": endRev})
		update(4)
	}
	if views[0].Game.Result != nil || views[0].Left != 59 {
		t.Fatal("再次开局失败")
	}
	original := views[3]
	clients[3].Close()
	update(3)
	if views[0].Game == nil || views[0].Online[3] || views[0].Rev != original.Rev {
		t.Fatal("离线不应打断当前牌局")
	}
	send(4, command{Type: "join", Room: original.Room})
	if !strings.Contains(string(read(4)), "error") {
		t.Fatal("其他人不能顶替离线玩家")
	}
	send(4, command{Type: "resume", Room: original.Room, Token: original.Token})
	clients[3] = clients[4]
	update(4)
	if !views[0].Online[3] || views[3].Token != original.Token || views[3].Rev != original.Rev ||
		!slices.Equal(views[3].Hand, original.Hand) {
		t.Fatal("重连没有回到原座位和原手牌")
	}
}

func TestMissingTile(t *testing.T) {
	l := &lobby{}
	r := &room{game: &game{Wall: []int{2}}, rev: 4}
	r.game.Players[0].Hand = []int{0, 1}
	c := &client{room: r, out: make(chan []byte, 1)}
	r.seats[0] = c
	for _, raw := range []string{`{"type":"discard","rev":4}`, `{"type":"discard","tile":null,"rev":4}`} {
		var cmd command
		if err := json.Unmarshal([]byte(raw), &cmd); err != nil {
			t.Fatal(err)
		}
		if l.act(c, cmd) == "" || r.rev != 4 {
			t.Fatal("缺失牌值不能当作一万")
		}
	}
	var valid command
	if err := json.Unmarshal([]byte(`{"type":"discard","tile":0,"rev":4}`), &valid); err != nil {
		t.Fatal(err)
	}
	if msg := l.act(c, valid); msg != "" {
		t.Fatal(msg)
	}
	r.timer.Stop()
}

func TestPrivateMoves(t *testing.T) {
	g := game{Turn: 2, Claim: true}
	g.Players[0].Melds = []move{{"anGang", 8}, {"peng", 9}, {"anGang", 10}}
	if g.view(2).Turn != 2 || g.view(1).Turn != -1 || g.view(0).Turn != -1 {
		t.Fatal("等待响应时只有本人可见座位")
	}
	other := g.view(1).Players[0].Melds
	own := g.view(0).Players[0].Melds
	if other[0].Tile != -1 || other[1].Tile != 9 || other[2].Tile != -1 || own[0].Tile != 8 || own[2].Tile != 10 {
		t.Fatal("暗杠只对本人显示牌面")
	}
}
