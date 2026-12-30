package main

import (
	"bytes"
	"fmt"
	"log"
	"strings"
	"testing"
	"time"
)

func TestRoundLog(t *testing.T) {
	var out bytes.Buffer
	prev := log.Writer()
	log.SetOutput(&out)
	defer log.SetOutput(prev)

	l, r := reconnectTable(t)
	east := r.seats[0]
	token := r.tokens[0]
	reconnectAct(t, l, east, command{Type: "chat", Text: "私密消息"})
	if l.act(east, command{Type: "非法\nevent=hu", Token: token}) == "" {
		t.Fatal("非法命令未拒绝")
	}
	badTile := -7
	if l.act(east, command{Type: "discard", Tile: &badTile, Rev: r.rev}) == "" {
		t.Fatal("越界牌值未拒绝")
	}
	l.leave(east)
	east = reconnectPeer()
	reconnectAct(t, l, east, command{Type: "resume", Room: r.id, Token: token})
	first := reconnectView(t, east).RoundID

	// 让每次响应都超时，直到流局，再用同一个房号继续。
	for i := 0; r.playing() && i < 120; i++ {
		r.deadline = time.Now()
		rev := r.rev
		if !l.expire(r, rev) || l.expire(r, rev) {
			t.Fatal("超时应只生效一次")
		}
	}
	end := r.rev
	if first == "" || r.roundID != first || r.playing() {
		t.Fatal("重连到流局应沿用同一牌局编号")
	}
	for _, c := range r.seats {
		reconnectAct(t, l, c, command{Type: "ready", Rev: end})
	}
	next := reconnectView(t, east)
	if next.RoundID == "" || next.RoundID == first {
		t.Fatal("再来一局没有换号")
	}
	if msg := l.act(east, command{Type: "ready", Rev: end}); msg != "准备消息已过期" {
		t.Fatalf("上局的准备请求判错 %q", msg)
	}
	log.SetOutput(prev)
	data := out.String()
	for _, private := range []string{token, "私密消息", "非法", "event=hu"} {
		if strings.Contains(data, private) {
			t.Fatal("记录了凭证、原始消息或伪造事件")
		}
	}
	var lines []string
	for _, line := range strings.Split(data, "\n") {
		if strings.Contains(line, "round="+first+" ") {
			if !strings.Contains(line, fmt.Sprintf("room=%s seq=%d ", r.id, len(lines)+1)) {
				t.Fatalf("日志不连续 %s", line)
			}
			lines = append(lines, line)
		}
	}
	trace := strings.Join(lines, "\n")
	for event, want := range map[string]int{"create": 1, "join": 4, "start": 1, "deal": 4,
		"disconnect": 1, "resume": 1, "reject": 2, "draw": 60, "discard": 60, "end": 1} {
		if got := strings.Count(trace, "event="+event+" "); got != want {
			t.Errorf("%s 有 %d 条，期望 %d", event, got, want)
		}
	}
	if !strings.Contains(trace, "request=discard invalidTile=-7") || !strings.Contains(trace, "source=timeout") ||
		!strings.Contains(trace, "result=流局") || !strings.Contains(trace, "points=[0 0 0 0]") ||
		!strings.Contains(data, "round="+next.RoundID+" room="+r.id+" seq=1 ") {
		t.Fatal("未正确记录超时、流局或下一局")
	}
}

func TestDuplicateQuickLog(t *testing.T) {
	playing := &room{id: "100001", quick: true, game: newGame()}
	waiting := &room{id: "100002", quick: true}
	playing.beginRound()
	waiting.beginRound()
	playing.tokens[0] = strings.Repeat("a", 32)
	l := &lobby{rooms: map[string]*room{playing.id: playing, waiting.id: waiting}}
	cmd := command{Type: "quick", Token: playing.tokens[0]}
	if l.act(reconnectPeer(), cmd) == "" || playing.logSeq != 2 || waiting.logSeq != 1 {
		t.Fatal("重复匹配应只在原房间记录拒绝，不能记到候选房间")
	}
}

func TestLogOfflineFinish(t *testing.T) {
	var out bytes.Buffer
	prev := log.Writer()
	log.SetOutput(&out)
	defer log.SetOutput(prev)

	// 东打三条，西超时过，南家 AI 摸红中胡七对。唯一真人在响应期间离线。
	g := &game{Drawn: true, Wall: []int{red, 0, 4, 5, 26, 1}}
	g.Players[0].Hand = []int{20}
	g.Players[1].Hand = []int{0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6}
	g.Players[2].Hand = []int{20, 20}
	r := &room{id: "123456", game: g, quick: true}
	r.bots[1] = true
	r.beginRound()
	l := &lobby{rooms: map[string]*room{r.id: r}}
	east := reconnectPeer()
	east.room, r.seats[0] = r, east
	tile := 20
	reconnectAct(t, l, east, command{Type: "discard", Tile: &tile})
	l.leave(east)
	for range 2 {
		r.deadline = time.Now()
		if !l.expire(r, r.rev) {
			t.Fatal("自动操作未生效")
		}
	}
	log.SetOutput(prev)
	if l.rooms[r.id] != nil || strings.Count(out.String(), "event=end ") != 1 {
		t.Fatal("无人房间必须先结算一次再回收")
	}
	trace := out.String()
	for _, want := range []string{
		"event=discard seat=东 source=player tile=三条 claim=西",
		"event=disconnect seat=东",
		"event=pass seat=西 source=timeout tile=三条 from=东",
		"event=draw seat=南 tile=红中 afterKong=false left=5",
		"event=hu seat=南 source=ai tile=红中",
		"event=end result=自摸 winner=南 kind=七对",
		"buy=4 codes=一万,五万,六万,九条 hits=3 kong=[0 0 0 0] points=[-4 12 -4 -4]",
		"event=close",
	} {
		var found bool
		_, trace, found = strings.Cut(trace, want)
		if !found {
			t.Fatalf("日志缺少或乱序 %q\n%s", want, out.String())
		}
	}
}
