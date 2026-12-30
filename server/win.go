package main

// 0..8 万，9..17 筒，18..26 条，27 红中。
const red = 27

type counts [red + 1]int

func countTiles(hand []int) (c counts) {
	for _, t := range hand {
		c[t]++
	}
	return c
}

// 玩家和 AI 都只能按本人手牌、牌河及可见副露排除已见完的牌。
func (g *game) visibleTiles(seat int) counts {
	seen := countTiles(g.Players[seat].Hand)
	for i, p := range g.Players {
		for _, t := range p.River {
			seen[t]++
		}
		for _, m := range p.Melds {
			if m.Type == "peng" {
				seen[m.Tile] += 3
			} else if m.Type != "anGang" || i == seat {
				seen[m.Tile] += 4
			}
		}
	}
	return seen
}

// 等摸时返回当前听口，待出牌时按可打出的牌值返回预览。弃牌仍算已见。
func (g *game) waits(seat int) ([]int, map[int][]int) {
	if g.Result != nil || len(g.Wall) == 0 {
		return nil, nil
	}
	p := &g.Players[seat]
	open := len(p.Melds)
	size := 14 - 3*open
	if len(p.Hand) != size-1 && len(p.Hand) != size {
		return nil, nil
	}
	seen := g.visibleTiles(seat)
	c := countTiles(p.Hand)
	if len(p.Hand) == size-1 {
		return winningDraws(c, open, seen), nil
	}
	after := make(map[int][]int)
	for t, n := range c {
		if n == 0 {
			continue
		}
		c[t]--
		if wins := winningDraws(c, open, seen); len(wins) > 0 {
			after[t] = wins
		}
		c[t]++
	}
	return nil, after
}

// c 为等摸时的手牌。玩家提示和 AI 试算用同一套听口。
func winningDraws(c counts, open int, seen counts) []int {
	c[red]++
	if !canWinCounts(c, open) { // 万能牌也胡不了就无需逐张试。
		return nil
	}
	c[red]--
	var wins []int
	for t, n := range seen {
		if n < 4 {
			c[t]++
			if canWinCounts(c, open) {
				wins = append(wins, t)
			}
			c[t]--
		}
	}
	return wins
}

func sevenPairs(c counts) bool {
	odd := 0
	for _, n := range c[:red] {
		odd += n % 2
	}
	return odd <= c[red]
}

// 每副已碰、杠的牌都占一个面子，七对只允许门清。
func canWin(hand []int, open int) bool {
	return len(hand) == 14-3*open && canWinCounts(countTiles(hand), open)
}

func canWinCounts(c counts, open int) bool {
	if open == 0 && sevenPairs(c) {
		return true
	}
	for t, n := range c {
		if n == 0 {
			continue
		}
		pair := c
		pair[t]--
		if pair[t] > 0 {
			pair[t]--
		} else if pair[red] > 0 {
			pair[red]--
		} else {
			continue
		}
		if meldable(pair) {
			return true
		}
	}
	return false
}

// 固定最小的实牌，分别尝试刻子和含这张牌的所有同花顺子。
// 用红中补缺时，也要考虑 8、9 缺 7 这样缺首张的顺子。
func meldable(c counts) bool {
	for t, n := range c[:red] {
		if n == 0 {
			continue
		}
		triple := c
		used := min(n, 3)
		triple[t] -= used
		triple[red] -= 3 - used
		if triple[red] >= 0 && meldable(triple) {
			return true
		}
		base := t / 9 * 9
		for start := max(base, t-2); start <= min(t, base+6); start++ {
			run := c
			for i := start; i < start+3; i++ {
				if run[i] > 0 {
					run[i]--
				} else {
					run[red]--
				}
			}
			if run[red] >= 0 && meldable(run) {
				return true
			}
		}
		return false
	}
	return c[red]%3 == 0
}
