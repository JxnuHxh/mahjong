package main

import "slices"

const botGain = 4 // 至少多四张未见牌，才为扩听而碰或改变一向听的弃牌。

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
	open := len(p.Melds)
	seven := open == 0 && pairs >= 5
	seen := g.visibleTiles(g.Turn)
	if !g.Claim {
		if !seven && kong.Type != "" {
			return kong
		}
		discard, _ := botDiscard(c, open, seen, seven)
		return discard
	}

	waits := winningDraws(c, open, seen)
	if len(waits) > 0 {
		if kong.Type != "" {
			after := c
			after[g.Last] -= 3
			// 四张牌都已可见，听口相同就不会损失未见张数。
			if slices.Equal(waits, winningDraws(after, open+1, seen)) {
				return kong
			}
		}
		if (g.From+1)%4 == g.Turn {
			return pass // 已听且马上轮到自己摸牌。
		}
	} else if !seven {
		if kong.Type != "" {
			return kong
		}
		if botLinks(c, peng.Tile) < 3 {
			return peng
		}
	}

	// 原本会过时，试算碰后实际会打哪张。七对也可以转为普通胡。
	c[g.Last] -= 2
	_, outs := botDiscard(c, open+1, seen, false)
	if outs >= unseen(waits, seen)+botGain {
		return peng
	}
	return pass
}

func unseen(tiles []int, seen counts) int {
	total := 0
	for _, t := range tiles {
		total += 4 - seen[t]
	}
	return total
}

// 返回弃牌和打出后能自摸的未见张数，未听时返回零张。
func botDiscard(c counts, open int, seen counts, seven bool) (move, int) {
	best, distance, lowest, chosen := move{"discard", red}, 3, 100, 0
	widest, most := best, 0
	for t, n := range c[:red] {
		if n == 0 {
			continue
		}
		keep := botLinks(c, t) + 4*(n-1)
		if seven && n%2 == 0 {
			keep += 20
		}
		c[t]--
		steps, outs := 2, unseen(winningDraws(c, open, seen), seen)
		if outs > 0 {
			steps = 0
		} else if distance > 0 {
			outs = botImprovingDraws(c, open, seen)
			if outs > 0 {
				steps = 1
			}
		}
		c[t]++
		m := move{"discard", t}
		if steps < distance || steps == distance && outs > most {
			widest, most = m, outs
		}
		if steps < distance || steps == distance && keep < lowest {
			best, distance, lowest, chosen = m, steps, keep, outs
		}
	}
	if distance == 0 {
		if most > chosen+1 {
			return widest, most
		}
		return best, chosen
	}
	if most >= chosen+botGain {
		return widest, 0
	}
	return best, 0
}

// 用一张红中占住将来的自摸牌，枚举下一次弃牌，合并能进听的摸牌。
func botImprovingDraws(c counts, open int, seen counts) int {
	var useful [red + 1]bool
	total := 0
	c[red]++
	for t, n := range c[:red] {
		if n == 0 {
			continue
		}
		c[t]--
		for _, draw := range winningDraws(c, open, seen) {
			if useful[draw] {
				continue
			}
			// 摸后红中已见完时，确认还有其他牌能胡。
			nextSeen := seen
			nextSeen[draw]++
			if nextSeen[red] == 4 {
				next := c
				next[red]--
				next[draw]++
				if len(winningDraws(next, open, nextSeen)) == 0 {
					continue
				}
			}
			useful[draw] = true
			total += 4 - seen[draw]
		}
		c[t]++
	}
	return total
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
