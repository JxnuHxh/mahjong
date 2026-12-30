package main

import (
	"encoding/json"
	"testing"
	"time"
)

func TestQuickMatch(t *testing.T) {
	l := &lobby{rooms: make(map[string]*room)}
	friend, east, west := reconnectPeer(), reconnectPeer(), reconnectPeer()
	reconnectAct(t, l, friend, command{Type: "create"})
	reconnectAct(t, l, east, command{Type: "quick"})
	r := east.room
	defer func() {
		if r.timer != nil {
			r.timer.Stop()
		}
	}()
	if r == friend.room || friend.room.timer != nil || l.act(reconnectPeer(), command{Type: "join", Room: r.id}) == "" {
		t.Fatal("好友房和快速场必须隔离，好友房不得自动补位")
	}
	var s struct {
		Quick  bool    `json:"quick"`
		FillMS int64   `json:"fillMs"`
		Bots   [4]bool `json:"bots"`
		Online [4]bool `json:"online"`
	}
	if json.Unmarshal(<-east.out, &s) != nil || !s.Quick || s.FillMS < 2800 || s.FillMS > 3000 || l.expire(r, r.rev) {
		t.Fatal("第一名 AI 应在 3 秒后入座")
	}
	r.deadline = time.Now()
	if !l.expire(r, r.rev) || json.Unmarshal(<-east.out, &s) != nil ||
		s.Bots != [4]bool{false, true} || s.Online != [4]bool{true, true} || s.FillMS < 2800 || s.FillMS > 3000 || r.game != nil {
		t.Fatal("一次只能补一个空位，下一次再等 3 秒")
	}
	old, due := r.rev, r.deadline
	reconnectAct(t, l, west, command{Type: "quick"})
	if west.room != r || west.seat != 2 || r.deadline != due {
		t.Fatal("真人应坐到空位，不能推迟下一次补位")
	}
	r.deadline = time.Now()
	if l.expire(r, old) || !l.expire(r, r.rev) || !r.playing() || len(r.game.Wall) != 59 {
		t.Fatal("仅当前有效回调可补第四席并开局")
	}
	v := reconnectView(t, east)
	if v.Online != [4]bool{true, true, true, true} || v.TurnMS < 59000 {
		t.Fatal("混合桌开局应保留真人完整操作时限")
	}
}

func TestQuickCancel(t *testing.T) {
	l := &lobby{rooms: make(map[string]*room)}
	c := reconnectPeer()
	reconnectAct(t, l, c, command{Type: "quick"})
	r := c.room
	r.deadline = time.Now()
	l.expire(r, r.rev)
	old := r.rev
	<-c.out
	<-c.out
	reconnectAct(t, l, c, command{Type: "cancel"})
	var ack command
	if json.Unmarshal(<-c.out, &ack) != nil || ack.Type != "canceled" || c.room != nil || r.tokens[0] != "" {
		t.Fatal("取消成功后应释放位置、撤销凭证并告知本人")
	}
	l.leave(c)
	if len(l.rooms) != 0 || r.timer != nil || l.expire(r, old) {
		t.Fatal("等候时最后一人取消，应立即停表并回收快速场")
	}
}

func TestQuickOpeningDisconnect(t *testing.T) {
	l := &lobby{rooms: make(map[string]*room)}
	east := reconnectPeer()
	reconnectAct(t, l, east, command{Type: "quick"})
	r := east.room
	defer func() { r.timer.Stop() }()
	for range 2 {
		r.deadline = time.Now()
		l.expire(r, r.rev)
	}
	var waiting snapshot
	for len(east.out) > 0 {
		if err := json.Unmarshal(<-east.out, &waiting); err != nil {
			t.Fatal(err)
		}
	}
	// 末席入座，手机还没收到第一份手牌就断线，只能使用等待时的凭证。
	r.deadline = time.Now()
	l.expire(r, r.rev)
	due, rev := r.deadline, r.rev
	if l.act(east, command{Type: "cancel"}) == "" || r.seats[0] != east {
		t.Fatal("开局后迟到的取消不能把玩家移出牌桌")
	}
	l.leave(east)
	back := reconnectPeer()
	reconnectAct(t, l, back, command{Type: "resume", Room: waiting.Room, Token: waiting.Token})
	s := reconnectView(t, back)
	if waiting.Game != nil || len(waiting.Hand) > 0 || s.Seat != 0 || s.Rev != rev || len(s.Hand) != 14 || r.deadline != due {
		t.Fatal("应恢复到已经开始的原局，且不延长截止时间")
	}
}

func TestQuickFirstResponseLost(t *testing.T) {
	l, friend := reconnectTable(t)
	if l.act(reconnectPeer(), command{Type: "resume", Token: friend.tokens[0]}) == "" {
		t.Fatal("好友房仍须凭房号和本人凭证恢复")
	}
	for range 3 {
		reconnectAct(t, l, reconnectPeer(), command{Type: "quick"})
	}
	last := reconnectPeer()
	cmd := command{Type: "quick", Token: "0123456789abcdef0123456789abcdef"}
	reconnectAct(t, l, last, cmd)
	r := last.room
	defer r.timer.Stop()
	due := r.deadline
	if !r.playing() || last.seat != 3 {
		t.Fatal("第四位真人应直接开局")
	}
	// 从未收到服务端回复，手机只知道自己生成的凭证，连房号也不知道。
	l.leave(last)
	back := reconnectPeer()
	reconnectAct(t, l, back, command{Type: "resume", Token: cmd.Token})
	if s := reconnectView(t, back); s.Room != r.id || s.Seat != 3 || len(s.Hand) != 13 || r.deadline != due {
		t.Fatal("丢失第一条消息后应回到原座，保留倒计时")
	}
	for _, bad := range []command{
		cmd, {Type: "quick", Token: "short"}, {Type: "quick", Token: friend.tokens[0]},
		{Type: "resume", Token: cmd.Token, Room: friend.id},
	} {
		if l.act(reconnectPeer(), bad) == "" || r.seats[3] != back || len(l.rooms) != 2 {
			t.Fatal("重复或无效凭证不应创建新房或占用其他座位")
		}
	}
}

func TestQuickRound(t *testing.T) {
	l := &lobby{rooms: make(map[string]*room)}
	east, south := reconnectPeer(), reconnectPeer()
	east.voice = make(chan []byte, 1)
	reconnectAct(t, l, east, command{Type: "quick"})
	reconnectAct(t, l, south, command{Type: "quick"})
	r := east.room
	defer func() {
		if r.timer != nil {
			r.timer.Stop()
		}
	}()
	advance := func() {
		t.Helper()
		rev := r.rev
		r.deadline = time.Now()
		if !l.expire(r, rev) || r.rev != rev+1 || l.expire(r, rev) {
			t.Fatal("每个计时器只能推进一次")
		}
	}
	advance()
	advance()
	if s := reconnectView(t, east); !s.Voice || !s.Quick || s.FillMS != 0 || s.Bots != [4]bool{false, false, true, true} {
		t.Fatal("两人两 AI 应开局并允许真人语音")
	}
	old := r.tokens[1]
	l.leave(south)
	revision, due := r.rev, r.deadline
	south = reconnectPeer()
	reconnectAct(t, l, south, command{Type: "resume", Room: r.id, Token: old})
	if south.seat != 1 || r.rev != revision || r.deadline != due || r.bots[1] {
		t.Fatal("离线玩家不可被 AI 顶替，重连不能改变回合")
	}
	l.leave(south)
	// 轮到西家 AI 自摸。东家看到正常结算，不应显示真人超时代打。
	g := r.game
	g.Turn = 2
	g.Players[2].Hand = []int{0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, red}
	l.broadcast(r, false)
	if s := reconnectView(t, east); s.TurnMS < 1500 || s.TurnMS > 2000 || len(s.Moves) != 0 {
		t.Fatal("AI 行牌应等待 1.6 至 2 秒")
	}
	advance()
	var end snapshot
	if json.Unmarshal(<-east.out, &end) != nil || end.Auto || end.Voice || end.Game.Result.Winner != 2 ||
		end.Ready != r.bots || end.TurnMS != 0 || r.timer != nil {
		t.Fatal("结算时 AI 应已准备，且不能提前补离线真人")
	}
	reconnectAct(t, l, east, command{Type: "ready", Rev: end.Rev})
	if left := time.Until(r.deadline); r.game != nil || r.bots[1] || r.timer == nil || left < 2800*time.Millisecond || left > 3*time.Second {
		t.Fatal("真人点准备后空位重新等待 3 秒")
	}
	advance()
	if s := reconnectView(t, east); s.Voice || s.Left != 59 || !s.Bots[1] || r.tokens[1] != "" {
		t.Fatal("下一局补 AI 后应重新发牌，单人桌关闭语音")
	}
	if l.act(reconnectPeer(), command{Type: "resume", Room: r.id, Token: old}) == "" {
		t.Fatal("上局离线凭证不应占用 AI 座位")
	}
	// 保留本局直到结算，不能留下只有 AI 的常驻房间。
	l.leave(east)
	for i := 0; i < 160 && r.playing(); i++ {
		advance()
	}
	if r.playing() || len(l.rooms) != 0 || r.timer != nil {
		t.Fatal("无人快速场未正常打完并回收")
	}
}

func TestQuickClaimPrivacy(t *testing.T) {
	l, r := reconnectTable(t)
	r.quick = true
	r.game.Turn, r.game.Last, r.game.Claim = 1, 3, true
	r.game.Players[1].Hand = []int{3, 3}
	for _, bot := range []bool{false, true} {
		if bot {
			r.bots[1], r.seats[1], r.tokens[1] = true, nil, ""
		}
		start := time.Now()
		l.broadcast(r, false)
		if v := reconnectView(t, r.seats[0]); v.Game.Turn != -1 || v.TurnMS != 0 || len(v.Moves) != 0 {
			t.Fatal("不能通过座号或响应时长提前判断谁能碰杠")
		}
		if !bot {
			if v := reconnectView(t, r.seats[1]); v.Game.Turn != 1 || v.TurnMS < 59000 || len(v.Moves) == 0 {
				t.Fatal("响应本人应看到完整操作和时限")
			}
		} else if r.deadline.Before(start.Add(time.Second)) || time.Until(r.deadline) > 1300*time.Millisecond {
			t.Fatal("AI 碰杠响应应等待 1.0 至 1.3 秒")
		}
	}
}
