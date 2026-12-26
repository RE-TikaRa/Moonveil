package main

import (
	"context"
	"encoding/json"
	"fmt"
	"os"
	"time"

	observer "github.com/xtls/xray-core/app/observatory/command"
	handlers "github.com/xtls/xray-core/app/proxyman/command"
	router "github.com/xtls/xray-core/app/router/command"
	stats "github.com/xtls/xray-core/app/stats/command"
	"google.golang.org/grpc"
	"google.golang.org/grpc/credentials/insecure"
)

// A single short-lived gRPC connection serves the Android dashboard. Only
// handler tags cross this boundary, never the handlers' configuration.
func init() {
	if len(os.Args) < 3 || os.Args[1] != "moonveil-status" {
		return
	}
	if err := writeStatus(os.Args[2], os.Args[3:]); err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
	os.Exit(0)
}

func writeStatus(server string, groups []string) error {
	conn, err := grpc.NewClient(server, grpc.WithTransportCredentials(insecure.NewCredentials()))
	if err != nil {
		return err
	}
	defer conn.Close()
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	client := stats.NewStatsServiceClient(conn)
	system, err := client.GetSysStats(ctx, &stats.SysStatsRequest{}, grpc.WaitForReady(true))
	if err != nil {
		return err
	}
	report := map[string]any{"uptime": system.Uptime, "memory": system.Alloc}
	traffic, err := client.QueryStats(ctx, &stats.QueryStatsRequest{Pattern: "inbound>>>"})
	if err != nil {
		return err
	}
	report["traffic"] = traffic.Stat
	routing := router.NewRoutingServiceClient(conn)
	rules, err := routing.ListRule(ctx, &router.ListRuleRequest{})
	if err != nil {
		return err
	}
	report["rules"] = rules.Rules
	selected := make(map[string]string)
	for _, tag := range groups {
		info, err := routing.GetBalancerInfo(ctx, &router.GetBalancerInfoRequest{Tag: tag})
		if err != nil {
			return err
		}
		override := info.GetBalancer().GetOverride().GetTarget()
		principal := info.GetBalancer().GetPrincipleTarget().GetTag()
		if override != "" {
			selected[tag] = override
		} else if len(principal) == 1 {
			selected[tag] = principal[0]
		}
	}
	report["selected"] = selected
	if os.Getenv("MOONVEIL_OBSERVATORY") == "1" {
		status, err := observer.NewObservatoryServiceClient(conn).GetOutboundStatus(ctx, &observer.GetOutboundStatusRequest{})
		if err != nil {
			return err
		}
		report["observations"] = status.GetStatus().GetStatus()
	}
	handler := handlers.NewHandlerServiceClient(conn)
	in, err := handler.ListInbounds(ctx, &handlers.ListInboundsRequest{IsOnlyTags: true})
	if err != nil {
		return err
	}
	out, err := handler.ListOutbounds(ctx, &handlers.ListOutboundsRequest{})
	if err != nil {
		return err
	}
	var inTags, outTags []string
	for _, item := range in.Inbounds {
		inTags = append(inTags, item.Tag)
	}
	for _, item := range out.Outbounds {
		outTags = append(outTags, item.Tag)
	}
	report["inbounds"], report["outbounds"] = inTags, outTags
	return json.NewEncoder(os.Stdout).Encode(report)
}
