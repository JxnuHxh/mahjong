package main

import (
	"bytes"
	"encoding/json"
	"slices"
	"strconv"
	"testing"
	"time"
)

func reconnectPeer() *client {
	return &client{out: make(chan []byte, 128)} // 整局最多 60 次弃牌和 59 次过
}

func reconnectAct(t *testing.T, l *lobby, c *client, cmd command) {
	t.Helper()
	if msg := l.act(c, cmd); msg != "" {
		t.Fatal(msg)
	}
}

func reconnectView(t *testing.T, c *client) snapshot {
	t.Helper()
	var b []byte
	for len(c.out) > 0 {
		b = <-c.out
	}
	var s snapshot
	if json.Unmarshal(b, &s) != nil || s.Seat != c.seat || s.Token == "" || s.Token != c.room.tokens[c.seat] {
		t.Fatal("未收到本座位的令牌和快照")
	}
	for i, key := range c.room.tokens {
		if i != c.seat && !c.room.bots[i] && bytes.Contains(b, []byte(key)) {
			t.Fatal("座位令牌重复或泄露")
		}
	}
	return s
}

func reconnectTable(t *testing.T) (*lobby, *room) {
	t.Helper()
	l := &lobby{rooms: make(map[string]*room)}
	east := reconnectPeer()
	reconnectAct(t, l, east, command{Type: "create"})
	r := east.room
	t.Cleanup(func() {
		if r.timer != nil {
			r.timer.Stop()
		}
	})
	for range 3 {
		reconnectAct(t, l, reconnectPeer(), command{Type: "join", Room: r.id})
	}
	for _, c := range r.seats {
		reconnectView(t, c)
	}
	return l, r
}

func TestReconnectChatAndClock(t *testing.T) {
	l, r := reconnectTable(t)
	hand, rev, token := slices.Clone(r.game.Players[0].Hand), r.rev, r.tokens[0]
	deadline := time.Now().Add(21 * time.Second)
	r.deadline = deadline
	reconnectAct(t, l, r.seats[0], command{Type: "chat", Text: "稍等"})
	l.leave(r.seats[0])
	if !r.playing() || r.game.Turn != 0 || r.rev != rev || r.deadline != deadline || r.timer == nil || !slices.Equal(r.game.Players[0].Hand, hand) {
		t.Fatal("断线改变了牌局或时限")
	}
	for _, cmd := range []command{{Type: "join", Room: r.id}, {Type: "resume", Room: r.id}, {Type: "resume", Room: r.id, Token: "bad"}} {
		if l.act(reconnectPeer(), cmd) == "" || r.seats[0] != nil {
			t.Fatal("无效请求占用了保留座位")
		}
	}
	reconnectAct(t, l, r.seats[1], command{Type: "chat", Text: "等你"})
	east := reconnectPeer()
	reconnectAct(t, l, east, command{Type: "resume", Room: r.id, Token: token})
	s := reconnectView(t, east)
	want := []chatMessage{{"chat", 0, "稍等"}, {"chat", 1, "等你"}}
	if s.Seat != 0 || !s.Online[0] || s.Rev != rev || !slices.Equal(s.Hand, hand) || !slices.Equal(s.History, want) ||
		r.deadline != deadline || s.TurnMS < time.Until(deadline).Milliseconds() || s.TurnMS > 21000 {
		t.Fatal("未恢复原手牌、最近聊天及剩余时间")
	}
	for _, c := range r.seats[1:] {
		if len(reconnectView(t, c).History) != 0 {
			t.Fatal("不应向其他在线玩家重复推送历史聊天")
		}
	}
}

func TestReconnectHistoryWindow(t *testing.T) {
	l, r := reconnectTable(t)
	l.leave(r.seats[0])
	var sent [201]chatMessage
	for i := range sent {
		seat := 1 + i%3
		r.lastChat[seat] = time.Time{} // 测试时跳过一秒发言间隔。
		sent[i] = chatMessage{"chat", seat, strconv.Itoa(i + 1)}
		reconnectAct(t, l, r.seats[seat], command{Type: "chat", Text: sent[i].Text})
		for _, c := range r.seats[1:] {
			for len(c.out) > 0 {
				<-c.out
			}
		}
	}
	east := reconnectPeer()
	reconnectAct(t, l, east, command{Type: "resume", Room: r.id, Token: r.tokens[0]})
	if !slices.Equal(reconnectView(t, east).History, sent[1:]) {
		t.Fatal("重连应按顺序收到第 2 至 201 条聊天")
	}
}

func TestReconnectClaimTakeover(t *testing.T) {
	for _, typ := range []string{"peng", "gang"} {
		t.Run(typ, func(t *testing.T) {
			l, r := reconnectTable(t)
			// 排一副完整牌，东摸第四张五万，西有另三张。
			var deck [112]int
			for i := range deck {
				deck[i] = (i/4 + 4) % 28
			}
			g := r.game
			for k, seat := range []int{2, 1, 0, 3} {
				copy(g.Players[seat].Hand, deck[1+13*k:14+13*k])
			}
			g.Players[0].Hand[13] = deck[0]
			copy(g.Wall, deck[53:])
			five := 4
			reconnectAct(t, l, r.seats[0], command{Type: "discard", Tile: &five, Rev: r.rev})
			old, west, rev := r.seats[2], reconnectPeer(), r.rev
			deadline := time.Now().Add(11 * time.Second)
			r.deadline = deadline
			// 旧连接尚未触发 leave，由新连接直接接管。
			reconnectAct(t, l, west, command{Type: "resume", Room: r.id, Token: r.tokens[2]})
			s := reconnectView(t, west)
			if s.Seat != 2 || s.Game == nil || !s.Game.Claim || s.Game.Turn != 2 || s.Rev != rev ||
				s.TurnMS < time.Until(deadline).Milliseconds() || s.TurnMS > 11000 || !slices.Contains(s.Moves, move{typ, five}) {
				t.Fatal("未恢复碰杠窗口或原时限")
			}
			for i, c := range r.seats {
				if i != 2 {
					v := reconnectView(t, c)
					if v.Game == nil || v.Game.Turn != -1 || len(v.Moves) != 0 {
						t.Fatal("响应席泄露")
					}
				}
			}
			action := command{Type: typ, Tile: &five, Rev: rev}
			if l.act(old, action) == "" {
				t.Fatal("旧连接仍能操作")
			}
			l.leave(old)
			if r.seats[2] != west || r.deadline != deadline || r.rev != rev {
				t.Fatal("旧连接退出影响接管者")
			}
			reconnectAct(t, l, west, action)
			if g.Claim || g.Turn != 2 || g.Drawn != (typ == "gang") || !slices.Contains(g.Players[2].Melds, move{typ, five}) {
				t.Fatal("重连后碰杠结果错误")
			}
		})
	}
}

func TestReconnectRoundEnd(t *testing.T) {
	for _, n := range []int{0, 3, 4} {
		l, r := reconnectTable(t)
		g := r.game
		reconnectAct(t, l, r.seats[0], command{Type: "chat", Text: "本局消息"})
		for _, c := range r.seats[n:] {
			l.leave(c)
		}
		for step := 0; step < 120 && g.Result == nil; step++ {
			r.deadline = time.Now()
			if l.rooms[r.id] != r || !l.expire(r, r.rev) {
				t.Fatalf("%d 人在线时提前停表或回收", n)
			}
		}
		if g.Result == nil || g.Result.Winner != -1 || len(g.Wall) != 0 || r.timer != nil {
			t.Fatal("未完整流局或未停表")
		}
		if n == 0 {
			if l.rooms[r.id] != nil {
				t.Fatal("无人房间未回收")
			}
			continue
		}
		end := r.rev
		for i, c := range r.seats[:n] {
			reconnectAct(t, l, c, command{Type: "ready", Rev: end})
			if i < n-1 && r.game != g {
				t.Fatal("在线玩家未准备齐就切换牌局")
			}
		}
		if r.ready != [4]bool{} || l.rooms[r.id] != r || len(r.history) != 0 {
			t.Fatal("未保留房间并清空准备状态和上一局聊天")
		}
		if n == 3 {
			if r.game != nil || r.timer != nil {
				t.Fatal("缺人应回等候房")
			}
			reconnectAct(t, l, reconnectPeer(), command{Type: "join", Room: r.id})
		}
		if !r.playing() || len(r.game.Wall) != 59 || r.timer == nil {
			t.Fatal("四人到齐后未重新发牌")
		}
	}
}
