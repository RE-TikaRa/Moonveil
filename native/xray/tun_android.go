package main

import (
	"fmt"
	"io"
	"net"
	"os"
	"strconv"
	"time"

	"golang.org/x/sys/unix"
)

// The Android process launcher closes inherited descriptors. Receive the VPN
// descriptor in this process before Xray reads its own descriptor number.
func init() {
	if os.Getenv("MOONVEIL_PARENT") == "1" {
		go func() {
			_, _ = io.Copy(io.Discard, os.Stdin)
			_ = unix.Kill(os.Getpid(), unix.SIGTERM)
		}()
	}
	socket := os.Getenv("MOONVEIL_TUN_SOCKET")
	if socket == "" {
		return
	}
	if err := receiveTun(socket); err != nil {
		fmt.Fprintln(os.Stderr, "Android TUN:", err)
		os.Exit(1)
	}
}

func receiveTun(socket string) error {
	conn, err := net.DialTimeout("unix", "@"+socket, 5*time.Second)
	if err != nil {
		return err
	}
	defer conn.Close()
	if err := conn.SetReadDeadline(time.Now().Add(5 * time.Second)); err != nil {
		return err
	}
	control := make([]byte, unix.CmsgSpace(4))
	_, n, _, _, err := conn.(*net.UnixConn).ReadMsgUnix(make([]byte, 1), control)
	if err != nil {
		return err
	}
	messages, err := unix.ParseSocketControlMessage(control[:n])
	if err != nil || len(messages) != 1 {
		return fmt.Errorf("missing descriptor")
	}
	descriptors, err := unix.ParseUnixRights(&messages[0])
	if err != nil || len(descriptors) != 1 {
		return fmt.Errorf("invalid descriptor")
	}
	unix.CloseOnExec(descriptors[0])
	return os.Setenv("XRAY_TUN_FD", strconv.Itoa(descriptors[0]))
}
