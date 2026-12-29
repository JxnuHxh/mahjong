package main

import (
	"encoding/json"
	"reflect"
	"slices"
	"strings"
	"testing"
)

func TestRoomChat(t *testing.T) {
	a := &room{id: "100001", rev: 4, game: newGame()}
	b := &room{id: "100002", rev: 4, game: newGame()}
	l := &lobby{rooms: map[string]*room{a.id: a, b.id: b}}
	for _, r := range l.rooms {
		for i := range r.seats {
			r.seats[i] = &client{room: r, seat: i, out: make(chan []byte, 8)}
		}
	}
	before := *a.game
	before.Wall = slices.Clone(before.Wall)
	for i, p := range before.Players {
		before.Players[i].Hand = slices.Clone(p.Hand)
	}
	send := func(c *client, text string) string {
		return l.act(c, command{Type: "chat", Text: text})
	}
	limit := strings.Repeat("🀄", 60)
	for i, text := range []string{"  大家好！　", limit} {
		if err := send(a.seats[i], text); err != "" {
			t.Fatal(err)
		}
		want := map[string]any{"type": "chat", "seat": float64(i), "text": strings.TrimSpace(text)}
		for j, c := range a.seats {
			var got map[string]any
			if len(c.out) != 1 || json.Unmarshal(<-c.out, &got) != nil || !reflect.DeepEqual(got, want) {
				t.Fatalf("座位 %d 聊天消息错误，收到 %v，期望 %v", j, got, want)
			}
		}
	}
	if send(a.seats[1], "连发") == "" || send(a.seats[2], " 　\t") == "" ||
		send(a.seats[3], limit+"字") == "" || send(b.seats[0], "") == "" {
		t.Fatal("应拒绝连发、纯空白、超过 60 个码点和空消息")
	}
	wait := &room{id: "100003", rev: 1}
	wait.seats[0] = &client{room: wait, out: make(chan []byte, 8)}
	l.rooms[wait.id] = wait
	if send(wait.seats[0], "未开局") != "请等待四人入座" || send(&client{}, "未入房") == "" {
		t.Fatal("只有已开局的房间成员可以聊天")
	}
	for _, r := range l.rooms {
		for _, c := range r.seats {
			if c != nil && len(c.out) != 0 {
				t.Fatalf("房间 %s 收到跨房或无效消息", r.id)
			}
		}
	}
	if a.rev != 4 || !reflect.DeepEqual(*a.game, before) {
		t.Fatal("聊天改变了版本或牌局")
	}
	tile := before.Players[0].Hand[0]
	if err := l.act(a.seats[0], command{Type: "discard", Tile: &tile, Rev: 4}); err != "" || a.rev != 5 {
		t.Fatalf("聊天后用原版本出牌失败，rev=%d，错误 %s", a.rev, err)
	}
	a.timer.Stop()
}
