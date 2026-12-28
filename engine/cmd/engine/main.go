package main

import (
	"context"
	"flag"
	"fmt"
	"os"
	"os/signal"
	"syscall"

	"snmp-engine/internal/transport/cli"
)

func main() {
	// Parse CLI routing flags
	actionFlag := flag.String("action", "EXECUTE", "Action mode: EXECUTE | LISTEN_TRAPS")
	versionFlag := flag.Bool("version", false, "Print engine version and exit")
	hostFlag := flag.String("host", "0.0.0.0", "Bind IP address for LISTEN_TRAPS mode")
	portFlag := flag.Int("port", 10162, "UDP port for LISTEN_TRAPS mode")
	flag.Parse()

	// Handle version request
	if *versionFlag {
		fmt.Printf("snmp-engine version %s\n", cli.EngineVersion)
		os.Exit(0)
	}

	// Route based on execution mode
	switch *actionFlag {
	case "EXECUTE":
		handler := cli.NewHandler(os.Stdin, os.Stdout, os.Stderr)
		if err := handler.Execute(); err != nil {
			fmt.Fprintf(os.Stderr, "Fatal execution error: %v\n", err)
			os.Exit(1)
		}
		os.Exit(0)

	case "LISTEN_TRAPS":
		ctx, cancel := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
		defer cancel()
		addr := fmt.Sprintf("%s:%d", *hostFlag, *portFlag)
		handler := cli.NewHandler(os.Stdin, os.Stdout, os.Stderr)
		if err := handler.ListenTraps(ctx, addr); err != nil {
			fmt.Fprintf(os.Stderr, "Trap listener exited with error: %v\n", err)
			os.Exit(1)
		}
		os.Exit(0)

	default:
		fmt.Fprintf(os.Stderr, "Unknown action flag: %s\n", *actionFlag)
		os.Exit(1)
	}
}
