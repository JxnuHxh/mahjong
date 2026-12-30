package main

import "slices"

func (g *game) botMove() move {
	opts := g.moves(g.Turn)
	if len(opts) == 0 {
		return move{}
	}
	var kong, peng, pass move
	for _, m := range opts {
		switch m.Type {
		case "hu":
			return m
		case "gang", "anGang", "buGang":
			kong = m
		case "peng":
			peng = m
		case "pass":
			pass = m
		}
	}

	p := &g.Players[g.Turn]
	c := countTiles(p.Hand)
	pairs := c[red] // 红中可补单张，四张相同算两对。
	for _, n := range c[:red] {
		pairs += n / 2
	}
	seven := len(p.Melds) == 0 && pairs >= 5
	// 假设下一张是万能红中，复用胡牌判断检查听牌。听牌后不再碰或明杠。
	hand := slices.Clone(p.Hand)
	if g.Claim && (seven || canWin(append(hand, red), len(p.Melds))) {
		return pass
	}
	if !seven && kong.Type != "" {
		return kong
	}
	if g.Claim {
		if botLinks(c, peng.Tile) >= 3 {
			return pass
		}
		return peng
	}

	best, lowest := opts[0], 100
	for _, m := range opts {
		t := m.Tile
		if m.Type != "discard" || t == red {
			continue
		}
		// 牌形分最多 18。做七对时保对加 20，能听牌减 50，优先打分低的牌。
		keep := botLinks(c, t) + 4*(c[t]-1)
		if seven && c[t]%2 == 0 {
			keep += 20
		}
		i := slices.Index(hand, t)
		hand[i] = red
		if canWin(hand, len(p.Melds)) {
			keep -= 50
		}
		hand[i] = t
		if keep < lowest {
			best, lowest = m, keep
		}
	}
	return best
}

// 同花色相邻算两分，隔一张算一分。
func botLinks(c counts, t int) int {
	score := 0
	for _, d := range [...]int{-2, -1, 1, 2} {
		u := t + d
		if u >= 0 && u < red && u/9 == t/9 && c[u] > 0 {
			score++
			if d == -1 || d == 1 {
				score++
			}
		}
	}
	return score
}
