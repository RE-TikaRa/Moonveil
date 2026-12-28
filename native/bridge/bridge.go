package main

/*
#cgo LDFLAGS: -llog
#include <stdlib.h>
*/
import "C"

import (
	"bytes"
	"encoding/json"
	"io"
	"net"
	"net/netip"
	"net/url"
	"os"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"sync"
	"unsafe"

	"filippo.io/age"
	"github.com/metacubex/mihomo/common/convert"
	"github.com/metacubex/mihomo/common/utils"
	"github.com/metacubex/mihomo/component/dialer"
	"github.com/metacubex/mihomo/component/geodata"
	_ "github.com/metacubex/mihomo/component/geodata/standard"
	"github.com/metacubex/mihomo/component/mmdb"
	"github.com/metacubex/mihomo/component/process"
	"github.com/metacubex/mihomo/component/profile/cachefile"
	"github.com/metacubex/mihomo/component/resolver"
	"github.com/metacubex/mihomo/config"
	M "github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/dns"
	"github.com/metacubex/mihomo/hub"
	"github.com/metacubex/mihomo/hub/executor"
	"github.com/metacubex/mihomo/hub/route"
	"github.com/metacubex/mihomo/listener"
	LC "github.com/metacubex/mihomo/listener/config"
	"github.com/metacubex/mihomo/listener/http"
	"github.com/metacubex/mihomo/listener/sing_tun"
	"github.com/metacubex/mihomo/tunnel"
	"github.com/metacubex/mihomo/tunnel/statistic"
)

var tunLock sync.Mutex
var tunCloser io.Closer
var systemProxy *http.Listener
var openCache sync.Once

func init() {
	route.SwitchProxiesCallback = func(group, _ string) {
		statistic.DefaultManager.Range(func(conn statistic.Tracker) bool {
			if slices.Contains(conn.Chains(), group) {
				_ = conn.Close()
			}
			return true
		})
	}
}

func cstring(value *C.char) string {
	if value == nil {
		return ""
	}
	return C.GoString(value)
}

//export moonveilStart
func moonveilStart(storage, configPath, protector *C.char, identity unsafe.Pointer, size C.int) C.int {
	key := unsafe.Slice((*byte)(identity), int(size))
	defer clear(key)
	if socket := cstring(protector); socket != "" {
		dialer.DefaultSocketHook = protectSocket(socket)
		process.DefaultPackageNameResolver = packageResolver(socket)
	} else {
		dialer.DefaultSocketHook = nil
		process.DefaultPackageNameResolver = nil
	}
	// Mihomo opens one database per process. Session directories are disposable.
	openCache.Do(func() {
		M.SetHomeDir(cstring(storage))
		cachefile.Cache()
	})
	path := cstring(configPath)
	homeDir := filepath.Dir(path)
	M.SetHomeDir(homeDir)
	M.SetConfig(path)
	geodata.ClearGeoIPCache()
	geodata.ClearGeoSiteCache()
	mmdb.ReloadIP()
	mmdb.ReloadASN()
	if err := config.Init(homeDir); err != nil {
		return 1
	}
	content, err := os.ReadFile(path)
	if err != nil {
		return 2
	}
	resolver.StoreFakePoolState()
	raw, err := config.UnmarshalRawConfig(content)
	if err != nil {
		return 3
	}
	if len(key) != 0 {
		if _, err := age.ParseIdentities(bytes.NewReader(key)); err != nil {
			return 4
		}
		secret := string(key)
		for _, provider := range raw.ProxyProvider {
			if existing, _ := provider["age-secret-key"].(string); existing == "" {
				provider["age-secret-key"] = secret
			}
		}
	}
	cfg, err := config.ParseRawConfig(raw)
	if err != nil {
		return 3
	}
	hub.ApplyConfig(cfg)
	return 0
}

//export moonveilConvert
func moonveilConvert(data unsafe.Pointer, size C.int, length *C.int) unsafe.Pointer {
	input := unsafe.Slice((*byte)(data), int(size))
	// Mihomo logs the entire VLESS or VMess URI on invalid endpoint or early data.
	for line := range strings.Lines(string(input)) {
		scheme, body, _ := strings.Cut(strings.TrimSpace(line), "://")
		switch strings.ToLower(scheme) {
		case "vmess":
			if !strings.Contains(body, "@") {
				decoded := convert.DecodeBase64([]byte(body))
				if len(decoded) == len(body) || !json.Valid(decoded) {
					return nil
				}
				continue
			}
		case "vless":
		default:
			continue
		}
		link, err := url.Parse(strings.TrimSpace(line))
		if err != nil || link.Hostname() == "" || link.Port() == "" || link.User.Username() == "" {
			return nil
		}
		if ed := link.Query().Get("ed"); ed != "" {
			if _, err := strconv.Atoi(ed); err != nil {
				return nil
			}
		}
	}
	proxies, err := convert.ConvertsV2Ray(input)
	if err != nil {
		return nil
	}
	output, err := json.Marshal(proxies)
	if err != nil {
		return nil
	}
	defer clear(output)
	*length = C.int(len(output))
	return C.CBytes(output)
}

//export moonveilVerifyGeo
func moonveilVerifyGeo(path, kind *C.char) C.int {
	file, name := cstring(path), cstring(kind)
	if strings.HasSuffix(name, ".mmdb") {
		if mmdb.Verify(file) {
			return 1
		}
		return 0
	}
	data, err := os.ReadFile(file)
	if err != nil {
		return 0
	}
	loader, err := geodata.GetGeoDataLoader("standard")
	if err != nil {
		return 0
	}
	// Mihomo checks the CN entry before accepting a new DAT file.
	switch name {
	case "geoip.dat":
		records, err := loader.LoadIPByBytes(data, "CN")
		if err == nil && len(records) > 0 && (len(records[0].Ip) == 4 || len(records[0].Ip) == 16) {
			return 1
		}
	case "geosite.dat":
		records, err := loader.LoadSiteByBytes(data, "CN")
		if err == nil && len(records) > 0 && records[0].Value != "" {
			return 1
		}
	}
	return 0
}

//export moonveilTimeZone
func moonveilTimeZone(name *C.char, offset C.int) {
	utils.SetTimeZone(cstring(name), int(offset))
}

//export moonveilSystemDNS
func moonveilSystemDNS(servers *C.char) {
	var list []string
	if addresses := cstring(servers); addresses != "" {
		list = strings.Split(addresses, ",")
	}
	dns.UpdateSystemDNS(list)
	dns.FlushCacheWithDefaultResolver()
}

//export moonveilSetMode
func moonveilSetMode(name *C.char) C.int {
	var mode tunnel.TunnelMode
	if err := mode.UnmarshalText([]byte(cstring(name))); err != nil {
		return 1
	}
	tunnel.SetMode(mode)
	return 0
}

//export moonveilSystemProxy
func moonveilSystemProxy(enabled C.int) C.int {
	if enabled == 0 {
		if systemProxy != nil {
			_ = systemProxy.Close()
			systemProxy = nil
		}
		return 0
	}
	if systemProxy == nil {
		proxy, err := http.NewWithAuthenticate("127.0.0.1:0", tunnel.Tunnel, false)
		if err != nil {
			return 0
		}
		systemProxy = proxy
	}
	return C.int(netip.MustParseAddrPort(systemProxy.Address()).Port())
}

//export moonveilStop
func moonveilStop() {
	tunLock.Lock()
	if tunCloser != nil {
		_ = tunCloser.Close()
		tunCloser = nil
	}
	tunLock.Unlock()
	// Shutdown only closes Mihomo's own TUN. The next core reuses the same ports.
	listener.PatchInboundListeners(nil, tunnel.Tunnel, true)
	listener.PatchTunnel(nil, tunnel.Tunnel)
	listener.ReCreateHTTP(0, tunnel.Tunnel)
	listener.ReCreateSocks(0, tunnel.Tunnel)
	listener.ReCreateMixed(0, tunnel.Tunnel)
	listener.ReCreateRedir(0, tunnel.Tunnel)
	listener.ReCreateTProxy(0, tunnel.Tunnel)
	listener.ReCreateShadowSocks("", tunnel.Tunnel)
	listener.ReCreateVmess("", tunnel.Tunnel)
	listener.ReCreateTuic(LC.TuicServer{}, tunnel.Tunnel)
	dns.ReCreateServer("", nil, nil)
	executor.Shutdown()
	route.ReCreateServer(&route.Config{})
}

//export moonveilStartTun
func moonveilStartTun(fd C.int, stack, gateway, dns *C.char) C.int {
	tunLock.Lock()
	defer tunLock.Unlock()
	if tunCloser != nil {
		_ = tunCloser.Close()
		tunCloser = nil
	}

	tunStack, ok := M.StackTypeMapping[strings.ToLower(cstring(stack))]
	if !ok {
		tunStack = M.TunSystem
	}

	var v4, v6 []netip.Prefix
	for _, value := range strings.Split(cstring(gateway), ",") {
		value = strings.TrimSpace(value)
		if value == "" {
			continue
		}
		prefix, err := netip.ParsePrefix(value)
		if err != nil {
			return 4
		}
		if prefix.Addr().Is4() {
			v4 = append(v4, prefix)
		} else {
			v6 = append(v6, prefix)
		}
	}

	var hijack []string
	for _, value := range strings.Split(cstring(dns), ",") {
		value = strings.TrimSpace(value)
		if value != "" {
			hijack = append(hijack, net.JoinHostPort(value, "53"))
		}
	}

	options := LC.Tun{
		Enable:              true,
		Device:              sing_tun.InterfaceName,
		Stack:               tunStack,
		DNSHijack:           hijack,
		AutoRoute:           false,
		AutoDetectInterface: false,
		Inet4Address:        v4,
		Inet6Address:        v6,
		MTU:                 9000,
		FileDescriptor:      int(fd),
	}
	listener, err := sing_tun.New(options, tunnel.Tunnel)
	if err != nil {
		return 5
	}
	tunCloser = listener
	return 0
}

//export moonveilAge
func moonveilAge(data unsafe.Pointer, size C.int, key unsafe.Pointer, keySize C.int, operation C.int, length *C.int) unsafe.Pointer {
	var output []byte
	var err error
	input := unsafe.Slice((*byte)(data), int(size))
	material := unsafe.Slice((*byte)(key), int(keySize))
	defer clear(material)
	switch operation {
	case 0:
		output, err = encryptConfig(input, material)
	case 1:
		output, err = decryptConfig(input, material)
	case 2:
		output, err = publicKeys(material)
	case 3:
		_, err = age.ParseRecipients(bytes.NewReader(material))
		output = []byte{1}
	default:
		return nil
	}
	if err != nil {
		return nil
	}
	defer clear(output)
	*length = C.int(len(output))
	return C.CBytes(output)
}

//export moonveilAgeKeyPair
func moonveilAgeKeyPair(hybrid C.int, length *C.int) unsafe.Pointer {
	output, err := newIdentity(hybrid != 0)
	if err != nil {
		return nil
	}
	defer clear(output)
	*length = C.int(len(output))
	return C.CBytes(output)
}

func main() {}
