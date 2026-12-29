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

// 每副已碰、杠的牌都占一个面子，七对只允许门清。
func canWin(hand []int, open int) bool {
	if len(hand) != 14-3*open {
		return false
	}
	c := countTiles(hand)
	if open == 0 {
		odd := 0
		for _, n := range c[:red] {
			odd += n % 2
		}
		if odd <= c[red] {
			return true
		}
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
