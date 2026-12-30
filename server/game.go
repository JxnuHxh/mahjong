package main

import (
	"math/rand/v2"
	"slices"
)

type move struct {
	Type string `json:"type"`
	Tile int    `json:"tile"`
}

type player struct {
	Hand  []int  `json:"-"`
	Melds []move `json:"melds"`
	River []int  `json:"river"`
}

type result struct {
	Winner int    `json:"winner"` // -1 流局
	Hand   []int  `json:"hand"`
	Codes  []int  `json:"codes"`
	Hits   int    `json:"hits"`
	Points [4]int `json:"points"`
}

type game struct {
	Wall       []int     `json:"-"`
	Players    [4]player `json:"players"`
	Turn       int       `json:"turn"`
	Drawn      bool      `json:"drawn"`
	Last       int       `json:"last"` // -1 表示当前没有弃牌
	From       int       `json:"from"`
	Claim      bool      `json:"claim"`
	KongPoints [4]int    `json:"kongPoints"` // 本局暂记，流局清零
	Result     *result   `json:"result"`
}

func newGame() *game {
	g := &game{Wall: make([]int, 112), Last: -1}
	for i := range g.Wall {
		g.Wall[i] = i / 4
	}
	rand.Shuffle(len(g.Wall), func(i, j int) { g.Wall[i], g.Wall[j] = g.Wall[j], g.Wall[i] })
	for i := range g.Players {
		g.Players[i].Hand = g.Wall[:13:13]
		slices.Sort(g.Players[i].Hand)
		g.Wall = g.Wall[13:]
	}
	g.draw(0, false)
	return g
}

func (g *game) draw(seat int, afterKong bool) {
	g.Turn, g.Claim, g.Drawn = seat, false, true
	var t int
	if afterKong {
		n := len(g.Wall) - 1
		t, g.Wall = g.Wall[n], g.Wall[:n]
	} else {
		t, g.Wall = g.Wall[0], g.Wall[1:]
	}
	g.Players[seat].Hand = append(g.Players[seat].Hand, t)
}

// 服务端用同一份操作列表驱动按钮和校验请求。
func (g *game) moves(seat int) []move {
	if g.Result != nil || seat != g.Turn {
		return nil
	}
	p := &g.Players[seat]
	c := countTiles(p.Hand)
	if g.Claim {
		t := g.Last
		opts := []move{{"pass", 0}, {"peng", t}}
		if c[t] == 3 {
			opts = append(opts, move{"gang", t})
		}
		return opts
	}
	var opts []move
	for t, n := range c {
		if n > 0 {
			opts = append(opts, move{"discard", t})
		}
		if n == 4 && t != red && g.Drawn && len(g.Wall) > 0 {
			opts = append(opts, move{"anGang", t})
		}
	}
	if g.Drawn {
		for _, m := range p.Melds {
			if m.Type == "peng" && c[m.Tile] == 1 && len(g.Wall) > 0 {
				opts = append(opts, move{"buGang", m.Tile})
			}
		}
		if canWin(p.Hand, len(p.Melds)) {
			opts = append(opts, move{"hu", 0})
		}
	}
	return opts
}

func (p *player) remove(tile, n int) {
	for range n {
		i := slices.Index(p.Hand, tile)
		p.Hand = slices.Delete(p.Hand, i, i+1)
	}
	slices.Sort(p.Hand)
}

func (g *game) play(seat int, m move) bool {
	if !slices.Contains(g.moves(seat), m) {
		return false
	}
	p := &g.Players[seat]
	switch m.Type {
	case "discard":
		p.remove(m.Tile, 1)
		p.River = append(p.River, m.Tile)
		g.Last, g.From, g.Drawn = m.Tile, seat, false
		if len(g.Wall) == 0 {
			g.KongPoints = [4]int{}
			g.Result = &result{Winner: -1}
			return true
		}
		// 每种牌只有四张，最多一家能碰或杠这张弃牌。
		if m.Tile != red {
			for i, other := range g.Players {
				if i != seat && countTiles(other.Hand)[m.Tile] >= 2 {
					g.Turn, g.Claim = i, true
					return true
				}
			}
		}
		g.draw((seat+1)%4, false)
	case "pass":
		g.draw((g.From+1)%4, false)
	case "peng", "gang":
		from := &g.Players[g.From]
		from.River = from.River[:len(from.River)-1]
		g.Last, g.Claim = -1, false
		p.Melds = append(p.Melds, m)
		if m.Type == "peng" {
			p.remove(m.Tile, 2)
		} else {
			p.remove(m.Tile, 3)
			g.KongPoints[g.From] -= 3
			g.KongPoints[seat] += 3
			g.draw(seat, true)
		}
	case "anGang":
		p.remove(m.Tile, 4)
		p.Melds = append(p.Melds, m)
		collectFromOthers(&g.KongPoints, seat, 2)
		g.draw(seat, true)
	case "buGang":
		p.remove(m.Tile, 1)
		i := slices.Index(p.Melds, move{"peng", m.Tile})
		p.Melds[i] = m
		collectFromOthers(&g.KongPoints, seat, 1)
		g.draw(seat, true)
	case "hu":
		g.settle(seat)
	}
	return true
}

func collectFromOthers(points *[4]int, seat, amount int) {
	for i := range points {
		if i != seat {
			points[i] -= amount
			points[seat] += amount
		}
	}
}

func (g *game) settle(winner int) {
	hand := g.Players[winner].Hand
	n := 6
	if slices.Contains(hand, red) {
		n = 4
	}
	n = min(n, len(g.Wall))
	r := &result{Winner: winner, Hand: hand, Codes: g.Wall[:n], Points: g.KongPoints}
	g.Wall = g.Wall[n:]
	for _, tile := range r.Codes {
		if tile == red || tile%9 == 0 || tile%9 == 4 || tile%9 == 8 {
			r.Hits++
		}
	}
	collectFromOthers(&r.Points, winner, 1+r.Hits)
	g.Result = r
}
