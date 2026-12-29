package main

import (
	"encoding/json"
	"slices"
	"testing"
	"time"
)

func TestTurnTimeout(t *testing.T) {
	l := &lobby{}
	r := &room{game: newGame()}
	for i := range r.seats {
		r.seats[i] = &client{room: r, seat: i, out: make(chan []byte, 8)}
	}
	l.broadcast(r, false)
	rev, deadline := r.rev, r.deadline
	if turnLimit != 60*time.Second || l.expire(r, rev) {
		t.Fatal("未到 60 秒就出牌")
	}
	if msg := l.act(r.seats[2], command{Type: "chat", Text: "稍等"}); msg != "" {
		t.Fatal(msg)
	}
	tile := r.game.Players[0].Hand[0]
	cmd := command{Type: "discard", Tile: &tile, Rev: rev}
	if l.act(r.seats[1], cmd) == "" || r.deadline != deadline {
		t.Fatal("聊天或无效出牌改变了时限")
	}
	hand := slices.Clone(r.game.Players[0].Hand)
	r.deadline = time.Now()
	if l.act(r.seats[0], cmd) == "" || r.rev != rev+1 {
		t.Fatal("到期后必须自动操作一次，并拒绝迟到的手动出牌")
	}
	p := r.game.Players[0]
	if len(p.Hand) != 13 || len(p.River) != 1 || !slices.Contains(hand, p.River[0]) {
		t.Fatal("未从手牌随机打出一张")
	}
	for _, c := range r.seats {
		<-c.out // 开局
		<-c.out // 聊天
		var v snapshot
		if json.Unmarshal(<-c.out, &v) != nil || !v.Auto || v.TurnMS <= 59000 || v.TurnMS > 60000 || v.Game.Last != p.River[0] {
			t.Fatal("四家均应收到代打结果及新倒计时")
		}
	}
	r.deadline = time.Now()
	if l.expire(r, rev) {
		t.Fatal("旧回调不能推进新回合")
	}
	l.leave(r.seats[0])
	if r.timer == nil || r.game == nil || !l.expire(r, r.rev) {
		t.Fatal("离桌后仍需继续计时出牌")
	}
	r.timer.Stop()
}

func TestClaimTimeout(t *testing.T) {
	l := &lobby{}
	g := &game{Turn: 2, Claim: true, From: 0, Last: 3, Wall: []int{red}}
	g.Players[0].River = []int{3}
	g.Players[2].Hand = []int{3, 3, 3}
	r := &room{game: g}
	r.seats[0] = &client{room: r, out: make(chan []byte, 4)}
	l.broadcast(r, false)
	if l.expire(r, r.rev) {
		t.Fatal("碰杠窗口不能提前关闭")
	}
	r.deadline = time.Now()
	if !l.expire(r, r.rev) || g.Claim || g.Turn != 1 || len(g.Players[2].Hand) != 3 || len(g.Players[0].River) != 1 {
		t.Fatal("应自动过，原弃牌保留，下家摸牌")
	}
	if !slices.Equal(g.Players[1].Hand, []int{red}) || l.expire(r, r.rev) {
		t.Fatal("摸牌后应有独立的出牌时限")
	}
	r.deadline = time.Now()
	if !l.expire(r, r.rev) || g.Last != red || g.Result == nil || r.endRev != r.rev || r.timer != nil {
		t.Fatal("最后一张可以代打红中，流局后应停止计时并允许准备")
	}
}
