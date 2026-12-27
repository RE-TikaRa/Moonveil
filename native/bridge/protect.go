package main

import (
	"fmt"
	"net"
	"syscall"
	"time"

	"github.com/metacubex/mihomo/component/dialer"
)

func protectSocket(socket string) dialer.SocketControl {
	return func(network, address string, raw syscall.RawConn) error {
		var protected error
		err := raw.Control(func(fd uintptr) {
			conn, err := net.DialUnix("unix", nil, &net.UnixAddr{Name: "\x00" + socket, Net: "unix"})
			if err != nil {
				protected = err
				return
			}
			defer conn.Close()
			if err = conn.SetDeadline(time.Now().Add(5 * time.Second)); err == nil {
				_, _, err = conn.WriteMsgUnix([]byte{1}, syscall.UnixRights(int(fd)), nil)
			}
			if err != nil {
				protected = err
				return
			}
			var response [1]byte
			if _, err = conn.Read(response[:]); err != nil {
				protected = err
			} else if response[0] != 1 {
				protected = fmt.Errorf("VPN socket protection failed")
			}
		})
		if err != nil {
			return err
		}
		return protected
	}
}
