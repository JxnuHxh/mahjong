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

	seen := c
	for seat, player := range g.Players {
		for _, t := range player.River {
			seen[t]++
		}
		for _, m := range player.Melds {
			if m.Type == "anGang" && seat != g.Turn {
				continue
			}
			if m.Type == "peng" {
				seen[m.Tile] += 3
			} else {
				seen[m.Tile] += 4
			}
		}
	}
	best, distance, lowest, chosen := opts[0], 3, 100, 0
	widest, most := best, 0
	for _, m := range opts {
		t := m.Tile
		if m.Type != "discard" || t == red {
			continue
		}
		// 未见张数包含别人手里的牌，拟打出的牌仍算已见。
		keep := botLinks(c, t) + 4*(c[t]-1)
		if seven && c[t]%2 == 0 {
			keep += 20
		}
		i := slices.Index(hand, t)
		hand[i] = red
		steps, outs := 2, 0
		if canWin(hand, len(p.Melds)) {
			steps = 0
			for draw, n := range seen {
				if n >= 4 {
					continue
				}
				hand[i] = draw
				if canWin(hand, len(p.Melds)) {
					outs += 4 - n
				}
			}
		} else if distance > 0 && botOneAway(hand, len(p.Melds)) {
			steps = 1
		}
		hand[i] = t
		if outs > most {
			widest, most = m, outs
		}
		if steps < distance || steps == distance && keep < lowest {
			best, distance, lowest, chosen = m, steps, keep, outs
		}
	}
	// 只差一张时保留原有牌形偏好，但不能选已没有任何可胡牌的听口。
	if most > chosen+1 || chosen == 0 && most > 0 {
		return widest
	}
	return best
}

// 弃牌位置已用红中占位。再试换掉一张，判断牌形能否在下一次摸打后听牌。
func botOneAway(hand []int, open int) bool {
	for i, t := range hand {
		if t == red || i > 0 && hand[i-1] == t {
			continue
		}
		hand[i] = red
		ok := canWin(hand, open)
		hand[i] = t
		if ok {
			return true
		}
	}
	return false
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
