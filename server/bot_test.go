package main

import (
	"slices"
	"testing"
)

func TestBotMove(t *testing.T) {
	for _, tc := range []struct {
		name string
		hand []int
		last int // -1 表示自己摸牌
		want move
	}{
		{"七对可胡可暗杠先胡", []int{1, 1, 1, 1, 4, 4, 7, 7, 10, 10, 19, 19, 25, red}, -1, move{"hu", 0}},
		{"留五对不暗杠", []int{1, 1, 1, 1, 4, 4, 7, 7, 10, 10, 14, 18, 22, 26}, -1, move{"discard", 14}},
		{"留红中打孤张", []int{0, 1, 2, 6, 9, 10, 11, 13, 18, 19, 20, 22, 22, red}, -1, move{"discard", 6}},
		{"保二三万下一摸可转听", []int{1, 6, 7, 7, 10, 11, 11, 13, 14, 15, 25, 26, red, 2}, -1, move{"discard", 6}},
		{"拆对听牌", []int{0, 1, 2, 4, 4, 9, 10, 11, 14, 14, 18, 19, 20, 20}, -1, move{"discard", 20}},
		{"七对不碰", []int{0, 0, 4, 4, 8, 8, 12, 12, 16, 19, 21, 23, red}, 4, move{"pass", 0}},
		{"听牌不碰", []int{0, 0, 4, 5, 9, 10, 11, 13, 14, 15, 18, 19, 20}, 0, move{"pass", 0}},
		{"听牌不拆顺子明杠", []int{0, 1, 2, 2, 2, 3, 4, 9, 10, 11, 18, 19, 20}, 2, move{"pass", 0}},
		{"碰孤对", []int{0, 0, 4, 7, 10, 10, 12, 15, 18, 19, 22, 24, 26}, 0, move{"peng", 0}},
		{"明杠", []int{0, 0, 0, 4, 7, 10, 10, 12, 15, 18, 19, 22, 24}, 0, move{"gang", 0}},
		{"暗杠", []int{1, 2, 3, 7, 7, 7, 7, 10, 11, 12, 18, 19, 20, 22}, -1, move{"anGang", 7}},
		{"补杠", []int{1, 2, 3, 7, 10, 11, 12, 18, 19, 20, 22}, -1, move{"buGang", 7}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			g := game{Turn: 2, Drawn: tc.last < 0, Last: tc.last, Claim: tc.last >= 0, Wall: []int{3, 8}}
			g.Players[2].Hand = slices.Clone(tc.hand)
			if tc.want.Type == "buGang" {
				g.Players[2].Melds = []move{{"peng", 7}}
			}
			if m := g.botMove(); m != tc.want || !slices.Contains(g.moves(2), m) {
				t.Fatalf("得到 %v，想要 %v", m, tc.want)
			}
			g.Wall, g.Players[1].Hand = []int{red, 24}, []int{2, 5, 17}
			if g.botMove() != tc.want || !slices.Equal(g.Players[2].Hand, tc.hand) {
				t.Fatal("隐藏信息影响选择或策略改动了手牌")
			}
		})
	}
}

func TestBotWiderWait(t *testing.T) {
	g := game{Turn: 2, Drawn: true, Wall: []int{7, 8}}
	g.Players[2].Hand = []int{2, 3, 11, 11, 12, 14, 21, 22, 23, 26, 26, red, red, 2}
	g.Players[3].River = []int{2}
	// 留三四万可等二五万共八张，留三万对子只剩一张三万。其他听口相同。
	if m := g.botMove(); m != (move{"discard", 2}) {
		t.Fatalf("应拆三万对子保留两面，实际 %v", m)
	}
	// 对手手牌和暗杠面值不可见，不能影响决定。
	g.Players[0].Hand = []int{4, 4, 4, 4}
	g.Players[1].Melds = []move{{"anGang", 1}}
	if m := g.botMove(); m != (move{"discard", 2}) {
		t.Fatalf("不应根据对手暗牌改变选择，实际 %v", m)
	}
	// 两端都明杠在外时不能再把二五万算作有效听口。
	g.Players[0].Hand = nil
	g.Players[0].Melds = []move{{"buGang", 4}}
	g.Players[1].Melds = []move{{"gang", 1}}
	if m := g.botMove(); m != (move{"discard", 3}) {
		t.Fatalf("应考虑已明示的杠，实际 %v", m)
	}
}

func TestBotOneTileDifference(t *testing.T) {
	g := game{Turn: 2, Drawn: true, Wall: []int{5, 8}}
	g.Players[2].Hand = []int{3, 3, 11, 11, 14, 15, 15, 16, 17, 19, 19, 25, 25, 16}
	// 七对单等，九筒比六筒少一张时，保留原来的弃牌偏好。
	g.Players[1].River = []int{17}
	if m := g.botMove(); m != (move{"discard", 14}) {
		t.Fatalf("只差一张时应沿用原选择，实际 %v", m)
	}
	// 仍只差一张，但九筒与红中都已见完，外面还有一张六筒。
	g.Players[1].River = []int{17, 17, 17, 14, 14, red, red, red, red}
	if m := g.botMove(); m != (move{"discard", 17}) {
		t.Fatalf("应保留唯一的有效听口，实际 %v", m)
	}
}

func TestBotFullGames(t *testing.T) {
	const games = 200
	actions := map[string]int{}
	draws, longest := 0, 0
	for i := range games {
		g := newGame()
		steps := 0
		for g.Result == nil {
			steps++
			m := g.botMove()
			if m.Type == "discard" && m.Tile == red && slices.Min(g.Players[g.Turn].Hand) != red {
				t.Fatal("还有普通牌时丢了红中")
			}
			if steps > 160 || !g.play(g.Turn, m) {
				t.Fatalf("第 %d 局第 %d 步无法推进，动作 %v", i+1, steps, m)
			}
			actions[m.Type]++
		}
		if g.Result.Winner < 0 {
			draws++
		}
		longest = max(longest, steps)
		if g.botMove() != (move{}) {
			t.Fatal("结算后仍有动作")
		}
	}
	t.Logf("%d 局，流局 %d，最长 %d 步，动作 %v", games, draws, longest, actions)
}
