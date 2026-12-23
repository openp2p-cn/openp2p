package openp2p

import (
	"errors"
	"net"
	"testing"
	"time"
)

func TestOverlayConnTCPWriteErrorClosesAndUnblocksRead(t *testing.T) {
	c1, c2 := net.Pipe()
	defer c2.Close()

	const oid uint64 = 900001
	oConn := newOverlayConn(&p2pApp{}, oid, true)
	oConn.connTCP = c1
	overlayConns.Store(oid, oConn)
	defer overlayConns.Delete(oid)

	readDone := make(chan error, 1)
	go func() {
		buf := make([]byte, 64)
		_, _, err := oConn.Read(buf)
		readDone <- err
	}()

	// Close peer end so Write fails immediately.
	c2.Close()
	if _, err := oConn.Write([]byte("ping")); err == nil {
		t.Fatal("expected Write to fail after peer closed")
	}

	if _, exists := overlayConns.Load(oid); exists {
		t.Fatal("expected overlayConn to be removed from overlayConns immediately on Write error")
	}

	select {
	case err := <-readDone:
		if err == nil {
			t.Fatal("expected blocked Read to return error after Close")
		}
	case <-time.After(2 * time.Second):
		t.Fatal("blocked TCP Read did not unblock promptly after Write failure")
	}

	if _, err := oConn.Write([]byte("after")); !errors.Is(err, ErrOverlayConnDisconnect) {
		t.Fatalf("expected ErrOverlayConnDisconnect on subsequent Write, got %v", err)
	}
}

func TestOverlayConnSharedUDPListenerPreservedOnClose(t *testing.T) {
	sharedListener, err := net.ListenUDP("udp", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 0})
	if err != nil {
		t.Fatalf("ListenUDP failed: %v", err)
	}
	defer sharedListener.Close()

	const oid uint64 = 900002
	oConn := newOverlayConn(&p2pApp{}, oid, true)
	oConn.connUDP = sharedListener
	oConn.remoteAddr = &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 12345}
	oConn.udpData = make(chan []byte, 4)
	oConn.lastReadUDPTs = time.Now()
	overlayConns.Store(oid, oConn)
	defer overlayConns.Delete(oid)

	readDone := make(chan error, 1)
	go func() {
		_, _, rerr := oConn.Read(make([]byte, 64))
		readDone <- rerr
	}()

	oConn.Close()
	oConn.Close() // idempotent

	if _, exists := overlayConns.Load(oid); exists {
		t.Fatal("expected shared-listener UDP overlayConn to be deleted from overlayConns on Close")
	}

	select {
	case rerr := <-readDone:
		if !errors.Is(rerr, ErrOverlayConnDisconnect) {
			t.Fatalf("expected ErrOverlayConnDisconnect, got %v", rerr)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("blocked UDP server Read did not unblock promptly after Close")
	}

	// Ensure sharedListener is STILL open and usable for other UDP sessions.
	sender, err := net.DialUDP("udp", nil, sharedListener.LocalAddr().(*net.UDPAddr))
	if err != nil {
		t.Fatalf("DialUDP failed: %v", err)
	}
	defer sender.Close()
	if _, err := sender.Write([]byte("hello")); err != nil {
		t.Fatalf("sender Write failed: %v", err)
	}
	sharedListener.SetReadDeadline(time.Now().Add(time.Second))
	buf := make([]byte, 16)
	n, _, err := sharedListener.ReadFromUDP(buf)
	if err != nil || string(buf[:n]) != "hello" {
		t.Fatalf("shared UDP listener was broken by overlayConn.Close(): n=%d err=%v", n, err)
	}

	// Enqueue after close must neither panic nor block.
	oConn.enqueueUDP([]byte("late-packet"))
}

func TestOverlayConnOwnedUDPClosedOnClose(t *testing.T) {
	sink, err := net.ListenUDP("udp", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 0})
	if err != nil {
		t.Fatalf("ListenUDP failed: %v", err)
	}
	defer sink.Close()

	ownedConn, err := net.DialUDP("udp", nil, sink.LocalAddr().(*net.UDPAddr))
	if err != nil {
		t.Fatalf("DialUDP failed: %v", err)
	}
	defer ownedConn.Close()

	const oid uint64 = 900003
	oConn := newOverlayConn(&p2pApp{}, oid, false)
	oConn.connUDP = ownedConn
	oConn.lastReadUDPTs = time.Now()
	overlayConns.Store(oid, oConn)
	defer overlayConns.Delete(oid)

	readDone := make(chan error, 1)
	go func() {
		_, _, rerr := oConn.Read(make([]byte, 64))
		readDone <- rerr
	}()

	oConn.Close()

	select {
	case rerr := <-readDone:
		if rerr == nil {
			t.Fatal("expected owned UDP Read to return error after Close")
		}
	case <-time.After(2 * time.Second):
		t.Fatal("blocked owned UDP Read did not unblock promptly after Close")
	}
}
