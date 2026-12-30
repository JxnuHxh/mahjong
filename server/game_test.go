package main

import (
	"slices"
	"testing"
)

func TestWin(t *testing.T) {
	for _, tc := range []struct {
		name string
		hand []int
		open int
		want bool
	}{
		{"平胡", []int{0, 1, 2, 9, 10, 11, 18, 19, 20, 22, 23, 24, 6, 6}, 0, true},
		{"七对含四张", []int{1, 1, 1, 1, 3, 3, 5, 5, 9, 9, 13, 13, 19, 19}, 0, true},
		{"七对补单张", []int{1, 1, 4, 4, 7, 7, 9, 9, 14, 14, 18, 18, 21, red}, 0, true},
		{"碰后不能七对", []int{1, 1, 4, 4, 7, 7, 9, 9, 14, 14, red}, 1, false},
		{"红中补首张", []int{7, 8, red, 10, 10}, 3, true},
		{"红中补中张", []int{9, 11, red, 20, 20}, 3, true},
		{"红中作将", []int{18, 19, 20, red, red}, 3, true},
		{"先拆刻子需回溯", []int{0, 0, 0, 1, 2, 2, 3, 4}, 2, true},
		{"跨花色", []int{7, 8, 9, 10, 10}, 3, false},
		{"不能跨两门补顺", []int{7, 9, red, 15, 15}, 3, false},
		{"少一张", []int{0, 1, 2, red}, 3, false},
	} {
		t.Run(tc.name, func(t *testing.T) {
			if got := canWin(tc.hand, tc.open); got != tc.want {
				t.Fatalf("canWin=%v, want %v", got, tc.want)
			}
		})
	}
}

func TestBuyCodes(t *testing.T) {
	for _, tc := range []struct {
		name    string
		pair    int
		wall    []int
		n, hits int
	}{
		{"有中摸四", red, []int{0, red, 3, 6, 8, 4}, 4, 2},
		{"无中摸六", 6, []int{9, 13, 17, 18, 22, 26, 0}, 6, 6},
		{"摸到红中不改变张数", 6, []int{red, 1, 2, 3, 5, 6}, 6, 1},
		{"牌不足", red, []int{8, 4}, 2, 2},
		{"最后一张胡", 6, nil, 0, 0},
	} {
		t.Run(tc.name, func(t *testing.T) {
			g := game{Turn: 2, Drawn: true, Wall: tc.wall}
			g.Players[2].Hand = []int{0, 1, 2, 9, 10, 11, 18, 19, 20, 22, 23, 24, 6, tc.pair}
			if !g.play(2, move{"hu", 0}) {
				t.Fatal("自摸失败")
			}
			r := g.Result
			p := 1 + tc.hits
			if r.Winner != 2 || !slices.Equal(r.Codes, tc.wall[:tc.n]) || r.Hits != tc.hits ||
				r.Points != [4]int{-p, -p, 3 * p, -p} || !slices.Equal(g.Wall, tc.wall[tc.n:]) {
				t.Fatalf("错误结算 %+v，剩余 %v", r, g.Wall)
			}
			if g.play(2, move{"hu", 0}) {
				t.Fatal("重复结算")
			}
		})
	}
}

func TestClaim(t *testing.T) {
	for _, action := range []string{"pass", "peng", "gang"} {
		g := game{Drawn: true, Wall: []int{3, 7}}
		g.Players[0].Hand = []int{2, 5}
		g.Players[2].Hand = []int{5, 5, 5, 6}
		if g.play(1, move{"discard", 5}) || g.play(0, move{"discard", 1}) ||
			!g.play(0, move{"discard", 5}) || g.Turn != 2 || !g.Claim ||
			g.play(2, move{"hu", 0}) || g.play(2, move{"chi", 5}) {
			t.Fatal("弃牌或抢碰校验不正确")
		}
		if action == "pass" {
			if !g.play(2, move{"pass", 0}) || g.Turn != 1 || g.Players[1].Hand[0] != 3 || len(g.Players[0].River) != 1 || g.KongPoints != [4]int{} {
				t.Fatal("过牌后应由下家摸牌")
			}
			continue
		}
		if !g.play(2, move{action, 5}) || g.Claim || len(g.Players[0].River) != 0 || len(g.Players[2].Melds) != 1 {
			t.Fatalf("吃进弃牌失败 %s", action)
		}
		if action == "peng" && (g.Drawn || !slices.Equal(g.Players[2].Hand, []int{5, 6}) || g.play(2, move{"buGang", 5}) || g.KongPoints != [4]int{}) {
			t.Fatal("碰后应直接出牌")
		}
		if action == "gang" && (!g.Drawn || !slices.Equal(g.Players[2].Hand, []int{6, 7})) {
			t.Fatal("明杠后应从尾部补牌")
		}
		if action == "gang" && g.KongPoints != [4]int{-3, 0, 3, 0} {
			t.Fatalf("明杠应只向出牌者收三分，实际 %v", g.KongPoints)
		}
	}
}

func TestKongWin(t *testing.T) {
	for _, tc := range []struct {
		kind string
		want [4]int
	}{
		{"gang", [4]int{18, -5, -8, -5}},
		{"anGang", [4]int{21, -7, -7, -7}},
		{"buGang", [4]int{18, -6, -6, -6}},
	} {
		g := game{Drawn: true, Wall: []int{0, 4, 9, red, 2, 1, 22}}
		p := &g.Players[0]
		p.Hand = []int{1, 2, 3, 10, 11, 12, 18, 19, 20, 22, 7}
		switch tc.kind {
		case "gang":
			g.Claim, g.Drawn, g.From, g.Last = true, false, 2, 7
			g.Players[2].River = []int{7}
			p.Hand = append(p.Hand, 7, 7)
		case "anGang":
			p.Hand = append(p.Hand, 7, 7, 7)
		case "buGang":
			p.Melds = []move{{"peng", 7}}
		}
		if !g.play(0, move{tc.kind, 7}) || !g.play(0, move{"hu", 0}) ||
			g.Result.Hits != 4 || len(p.Melds) != 1 || p.Melds[0].Type != tc.kind {
			t.Fatalf("%s 杠上开花失败", tc.kind)
		}
		if g.Result.Points != tc.want {
			t.Errorf("%s 杠上开花中四码，得分 %v，期望 %v", tc.kind, g.Result.Points, tc.want)
		}
	}
}

func TestKongsBeforeSettlement(t *testing.T) {
	for _, draw := range []bool{false, true} {
		g := game{Drawn: true, Wall: []int{6, 0, 4, 10, 11, 12, 14, 17, 16}}
		if draw {
			g.Wall = g.Wall[7:]
		}
		g.Players[0].Hand = []int{5}
		g.Players[2].Hand = []int{5, 5, 5, 7, 7, 7, 7, 8, 9, 10, 11, 12, 13}
		g.Players[3].Hand = []int{0, 1, 2, 9, 10, 11, 18, 19, 20, 22, 23, 24, 6}
		if !g.play(0, move{"discard", 5}) || !g.play(2, move{"gang", 5}) ||
			g.play(2, move{"gang", 5}) || !g.play(2, move{"anGang", 7}) {
			t.Fatal("先明杠再暗杠，应拒绝重复操作并可继续行牌")
		}
		if g.KongPoints != [4]int{-5, -2, 9, -2} || !g.play(2, move{"discard", 17}) {
			t.Fatalf("连杠后应累计暂记杠分并允许出牌，实际 %v", g.KongPoints)
		}
		if draw {
			if g.Result == nil || g.Result.Winner != -1 || g.Result.Points != [4]int{} || g.KongPoints != [4]int{} {
				t.Fatalf("流局应取消所有杠分，实际 %+v", g.Result)
			}
		} else if !g.play(3, move{"hu", 0}) || g.Result.Hits != 2 || g.Result.Points != [4]int{-8, -5, 6, 7} {
			t.Fatalf("西家连杠后北家自摸中两码，错误结算 %+v", g.Result)
		}
	}
}

func TestPlayToDraw(t *testing.T) {
	g := newGame()
	all := slices.Clone(g.Wall)
	for i, p := range g.Players {
		if (i == 0 && len(p.Hand) != 14) || (i != 0 && len(p.Hand) != 13) {
			t.Fatal("起手张数错误")
		}
		all = append(all, p.Hand...)
	}
	for _, n := range countTiles(all) {
		if n != 4 {
			t.Fatal("每种牌应有四张")
		}
	}
	discards := 0
	for g.Result == nil && discards <= 60 {
		seat := g.Turn
		m := move{"pass", 0}
		if !g.Claim {
			m = move{"discard", g.Players[seat].Hand[0]}
			discards++
		}
		if !g.play(seat, m) {
			t.Fatal("牌局无法推进")
		}
	}
	if discards != 60 || g.Result == nil || g.Result.Winner != -1 || g.Result.Points != [4]int{} || len(g.Result.Codes) > 0 {
		t.Fatalf("流局错误，已出 %d 张", discards)
	}
}
