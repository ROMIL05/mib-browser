package main

import (
	"flag"
	"fmt"
	"os"

	"snmp-engine/internal/transport/cli"
)

func main() {
	// Parse CLI routing flags
	actionFlag := flag.String("action", "EXECUTE", "Action mode: EXECUTE | LISTEN_TRAPS")
	versionFlag := flag.Bool("version", false, "Print engine version and exit")
	portFlag := flag.Int("port", 162, "UDP port for LISTEN_TRAPS mode")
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
		fmt.Fprintf(os.Stderr, "LISTEN_TRAPS mode (port %d) will be implemented in Phase P6\n", *portFlag)
		os.Exit(1)

	default:
		fmt.Fprintf(os.Stderr, "Unknown action flag: %s\n", *actionFlag)
		os.Exit(1)
	}
}
