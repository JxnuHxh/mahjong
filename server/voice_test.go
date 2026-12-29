package main

import (
	"bytes"
	"testing"
	"time"
)

func TestTableVoice(t *testing.T) {
	l := &lobby{}
	r := &room{game: newGame(), rev: 8, deadline: time.Now().Add(turnLimit)}
	deadline := r.deadline
	for i := range r.seats {
		r.seats[i] = &client{seat: i, room: r, voice: make(chan []byte, 6)}
	}
	frame := append([]byte{0x44}, make([]byte, 60)...)
	for i, sender := range r.seats {
		l.relayVoice(sender, frame)
		for j, peer := range r.seats {
			if i == j {
				if len(peer.voice) != 0 {
					t.Fatal("不应听到自己")
				}
				continue
			}
			if len(peer.voice) != 1 || !bytes.Equal(<-peer.voice, append([]byte{byte(i)}, frame...)) {
				t.Fatalf("座位 %d 没收到来自 %d 的语音", j, i)
			}
		}
	}
	if r.rev != 8 || r.deadline != deadline || len(r.history) > 0 {
		t.Fatal("语音不得推进牌局、重置倒计时或写入聊天记录")
	}

	c := r.seats[0]
	l.relayVoice(&client{}, frame)
	l.relayVoice(&client{room: r, seat: 0, voice: c.voice}, frame)
	l.relayVoice(c, frame[:60])
	l.relayVoice(c, make([]byte, 61))
	c.voice = nil
	l.relayVoice(c, frame)
	c.voice = make(chan []byte, 6)
	r.game.Result = &result{}
	l.relayVoice(c, frame)
	r.game = nil
	l.relayVoice(c, frame)
	for _, peer := range r.seats {
		if len(peer.voice) != 0 {
			t.Fatal("未开局、结算、非加密、被替换或非法帧不应转发")
		}
	}
}

func TestVoiceBackpressure(t *testing.T) {
	l := &lobby{}
	r := &room{game: newGame()}
	c := &client{room: r, voice: make(chan []byte, 1)}
	slow := &client{room: r, seat: 1, voice: make(chan []byte, 1)}
	fast := &client{room: r, seat: 2, voice: make(chan []byte, 100)}
	r.seats = [4]*client{c, slow, fast, nil}
	frame := append([]byte{0x44}, make([]byte, 60)...)
	for range 100 {
		l.relayVoice(c, frame)
	}
	if len(slow.voice) != 1 || len(fast.voice) < 2 || len(fast.voice) >= 100 {
		t.Fatalf("慢连接不得阻塞同桌，发言过快应丢帧，收到 %d 和 %d", len(slow.voice), len(fast.voice))
	}
}
