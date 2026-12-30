package main

import (
	"encoding/json"
	"slices"
	"testing"
)

func TestWaitsBySeat(t *testing.T) {
	l, r := reconnectTable(t)
	g := &game{Drawn: true, Last: -1, Wall: []int{19, 12, 2}}
	r.game = g
	g.Players[0].Hand = []int{0, 1, 2, 6, 6, 9, 10, 11, 18, 19, 20, 22, 23, 8}
	g.Players[1].Hand = []int{0, 0, 4, 4, 8, 8, 9, 9, 13, 13, 17, 17, 22}
	g.Players[2].Hand = []int{0, 1, 3, 5, 7, 9, 11, 13, 15, 17, 19, 21, 23}
	l.broadcast(r, false)
	east, south, west := reconnectView(t, r.seats[0]), reconnectView(t, r.seats[1]), reconnectView(t, r.seats[2])
	if len(east.Waits) != 0 || !slices.Equal(east.DiscardWaits[8], []int{21, 24, red}) || len(east.DiscardWaits[6]) != 0 {
		t.Fatalf("打九万听四条、七条和红中，拆将不听，实际 %v", east.DiscardWaits)
	}
	if !slices.Equal(south.Waits, []int{22, red}) || len(south.DiscardWaits) != 0 || len(west.Waits)+len(west.DiscardWaits) != 0 {
		t.Fatalf("七对听口或各家私有提示错误，南 %v，西 %v", south.Waits, west.Waits)
	}
	if !g.play(0, move{"discard", 8}) || !g.Claim {
		t.Fatal("南家应能碰九万")
	}
	l.broadcast(r, false)
	if s := reconnectView(t, r.seats[0]); !slices.Equal(s.Waits, east.DiscardWaits[8]) || len(s.DiscardWaits) != 0 {
		t.Fatalf("出牌后与预览不一致 %v", s.Waits)
	}
	if s := reconnectView(t, r.seats[1]); !slices.Equal(s.Waits, south.Waits) {
		t.Fatal("等待选择碰或过时应保留原听口")
	}
	l.leave(r.seats[0])
	back := reconnectPeer()
	reconnectAct(t, l, back, command{Type: "resume", Room: r.id, Token: east.Token})
	if s := reconnectView(t, back); !slices.Equal(s.Waits, east.DiscardWaits[8]) || len(s.DiscardWaits) != 0 {
		t.Fatalf("回桌后未恢复听口 %v", s.Waits)
	}
}

func TestWaitsAfterPeng(t *testing.T) {
	g := game{Turn: 1, Claim: true, From: 0, Last: 8, Wall: []int{19, 12, 2}}
	g.Players[0].River = []int{8}
	g.Players[1].Hand = []int{0, 1, 2, 3, 6, 6, 8, 8, 9, 10, 11, 22, 23}
	if !g.play(1, move{"peng", 8}) {
		t.Fatal("应能碰九万")
	}
	now, after := g.waits(1)
	if len(now) != 0 || !slices.Equal(after[3], []int{21, 24, red}) {
		t.Fatalf("碰牌后可打四万听四条、七条和红中，实际 %v", after)
	}
}

func TestWaitsVisibility(t *testing.T) {
	l, r := reconnectTable(t)
	g := &game{Turn: 1, Drawn: true, Wall: []int{0, 1}}
	r.game = g
	g.Players[0] = player{Hand: []int{0, 1, 2, 6, 6, 9, 10, 11, 22, 23}, Melds: []move{{"peng", 16}}}
	g.Players[1].Hand = []int{24, 24, 24, 24}
	g.Players[2].Melds = []move{{"anGang", 21}}
	check := func(want ...int) {
		t.Helper()
		l.broadcast(r, false)
		var got snapshot
		if err := json.Unmarshal(<-r.seats[0].out, &got); err != nil {
			t.Fatal(err)
		}
		if !slices.Equal(got.Waits, want) || len(got.DiscardWaits) != 0 {
			t.Fatalf("听口 %v，期望 %v", got.Waits, want)
		}
	}
	check(21, 24, red) // 别人暗杠、手牌和牌墙不影响提示。
	g.Players[1].Hand = nil
	g.Players[1].Melds = []move{{"buGang", 24}}
	g.Players[2].Melds = []move{{"peng", 21}}
	check(21, red)
	g.Players[3].River = []int{21, red, red, red, red}
	check()
	g.Players[3].River = nil
	g.Wall = nil
	check()
	g.Wall, g.Result = []int{19}, &result{Winner: 1}
	check()
}

func TestWaitsAfterKong(t *testing.T) {
	g := game{Wall: []int{1}}
	g.Players[0] = player{
		Hand:  []int{red},
		Melds: []move{{"anGang", 1}, {"gang", 13}, {"buGang", 20}, {"peng", 8}},
	}
	waits, _ := g.waits(0)
	if len(waits) != 25 || slices.Contains(waits, 1) || slices.Contains(waits, 13) || slices.Contains(waits, 20) {
		t.Fatalf("四副露单红中应听所有未见完的牌，实际 %v", waits)
	}
	g.Players[0].Hand = []int{red, 8}
	_, after := g.waits(0)
	if slices.Contains(after[8], 8) || !slices.Equal(after[red], []int{red}) {
		t.Fatalf("打出第四张后不可再听同一张，实际 %v", after)
	}
}
