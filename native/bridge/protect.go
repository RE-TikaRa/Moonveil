package main

import (
	"encoding/binary"
	"fmt"
	"io"
	"net"
	"net/netip"
	"syscall"
	"time"

	"github.com/metacubex/mihomo/component/dialer"
	"github.com/metacubex/mihomo/component/process"
	M "github.com/metacubex/mihomo/constant"
)

func packageResolver(socket string) process.PackageNameResolver {
	return func(metadata *M.Metadata) (string, error) {
		if metadata.RawSrcAddr == nil || metadata.RawDstAddr == nil {
			return "", process.ErrInvalidNetwork
		}
		protocol := byte(syscall.IPPROTO_TCP)
		if metadata.NetWork == M.UDP {
			protocol = syscall.IPPROTO_UDP
		}
		request := []byte{protocol}
		for _, addr := range []net.Addr{metadata.RawSrcAddr, metadata.RawDstAddr} {
			endpoint, err := netip.ParseAddrPort(addr.String())
			if err != nil {
				return "", err
			}
			ip := endpoint.Addr().As16()
			request = append(request, ip[:]...)
			request = binary.BigEndian.AppendUint16(request, endpoint.Port())
		}
		conn, err := net.DialUnix("unix", nil, &net.UnixAddr{Name: "\x00" + socket, Net: "unix"})
		if err != nil {
			return "", err
		}
		defer conn.Close()
		if err = conn.SetDeadline(time.Now().Add(2 * time.Second)); err != nil {
			return "", err
		}
		if _, err = conn.Write(request); err != nil {
			return "", err
		}
		name, err := io.ReadAll(conn)
		if err != nil {
			return "", err
		}
		if len(name) == 0 {
			return "", process.ErrNotFound
		}
		return string(name), nil
	}
}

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
