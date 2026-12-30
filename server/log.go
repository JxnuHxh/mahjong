package main

import (
	"fmt"
	"log"
	"math/rand/v2"
	"net"
	"strings"

	"github.com/gorilla/websocket"
)

var wind = [4]string{"东", "南", "西", "北"}

func tileName(t int) string {
	if t == red {
		return "红中"
	}
	return string([]rune("一二三四五六七八九")[t%9]) + [3]string{"万", "筒", "条"}[t/9]
}

func tileList(tiles []int) string {
	names := make([]string, len(tiles))
	for i, t := range tiles {
		names[i] = tileName(t)
	}
	return strings.Join(names, ",")
}

// 房间事件在 lobby.mu 内按发生顺序记录。重连、拒绝请求等不推进 rev，单独编号。
func (r *room) logf(format string, args ...any) {
	msg := fmt.Sprintf(format, args...)
	if r == nil {
		log.Printf("event=%s", msg)
		return
	}
	r.logSeq++
	log.Printf("round=%s room=%s seq=%d event=%s", r.roundID, r.id, r.logSeq, msg)
}

func (r *room) beginRound() {
	previous := r.roundID
	r.roundID, r.logSeq = fmt.Sprintf("%016x", rand.Uint64()), 0
	if previous == "" {
		r.logf("create quick=%t", r.quick)
	} else {
		r.logf("rematch previous=%s quick=%t", previous, r.quick)
	}
}

func (r *room) logDeal() {
	r.logf("start dealer=东 quick=%t", r.quick)
	for i, p := range r.game.Players {
		// newGame 已给庄家摸了第十四张，首摸与其他摸牌统一记录。
		r.logf("deal seat=%s ai=%t hand=%s", wind[i], r.bots[i], tileList(p.Hand[:13]))
	}
	r.logDraw(false)
}

func (r *room) logDraw(afterKong bool) {
	g := r.game
	h := g.Players[g.Turn].Hand
	r.logf("draw seat=%s tile=%s afterKong=%t left=%d", wind[g.Turn], tileName(h[len(h)-1]), afterKong, len(g.Wall))
}

// 真人、AI、超时共用此入口。只记录生效的动作和实际摸到的牌，不记录未摸的牌墙。
func (r *room) play(seat int, m move, source string) bool {
	g := r.game
	if !g.play(seat, m) {
		return false
	}
	tile := m.Tile
	if m.Type == "pass" {
		tile = g.Last
	} else if m.Type == "hu" {
		tile = g.Result.Hand[len(g.Result.Hand)-1]
	}
	kong := m.Type == "gang" || m.Type == "anGang" || m.Type == "buGang"
	detail := ""
	if m.Type == "peng" || m.Type == "gang" || m.Type == "pass" {
		detail = " from=" + wind[g.From]
	}
	if kong {
		detail += fmt.Sprintf(" kong=%v", g.KongPoints)
	}
	if g.Claim {
		detail += " claim=" + wind[g.Turn]
	}
	r.logf("%s seat=%s source=%s tile=%s%s", m.Type, wind[seat], source, tileName(tile), detail)
	if g.Result != nil {
		r.logEnd()
	} else if g.Drawn {
		r.logDraw(kong)
	}
	return true
}

func (r *room) logEnd() {
	g := r.game
	result := g.Result
	if result.Winner < 0 {
		r.logf("end result=流局 kong=%v points=%v", g.KongPoints, result.Points)
		return
	}
	kind := "普通胡"
	if len(g.Players[result.Winner].Melds) == 0 && sevenPairs(countTiles(result.Hand)) {
		kind = "七对"
	}
	r.logf("end result=自摸 winner=%s kind=%s hand=%s buy=%d codes=%s hits=%d kong=%v points=%v",
		wind[result.Winner], kind, tileList(result.Hand), len(result.Codes), tileList(result.Codes), result.Hits, g.KongPoints, result.Points)
}

// 客户端可任意填写 type、room 和 text。只记录已知动作名、数字和服务端给出的原因。
func (r *room) logReject(c *client, cmd command, reason string) {
	action, tile := cmd.Type, ""
	switch action {
	case "discard", "peng", "gang", "anGang", "buGang":
		if cmd.Tile != nil {
			if t := *cmd.Tile; t >= 0 && t <= red {
				tile = " tile=" + tileName(t)
			} else {
				tile = fmt.Sprintf(" invalidTile=%d", t)
			}
		}
	case "create", "join", "quick", "cancel", "resume", "chat", "ready", "pass", "hu":
	default:
		action = "unknown"
	}
	seat, rev := "-", 0
	if r != nil {
		rev = r.rev
		if c.room == r {
			seat = wind[c.seat]
		}
	}
	r.logf("reject seat=%s request=%s%s requestRev=%d rev=%d reason=%q", seat, action, tile, cmd.Rev, rev, reason)
}

func networkReason(op string, err error) string {
	if e, ok := err.(*websocket.CloseError); ok {
		return fmt.Sprintf("ws_%d", e.Code)
	}
	if err == websocket.ErrReadLimit {
		return "read_limit"
	}
	if e, ok := err.(net.Error); ok && e.Timeout() {
		return op + "_timeout"
	}
	return op + "_error"
}
