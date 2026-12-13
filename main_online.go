//go:build !offlineweb

package main

import "os"

func main() {
	os.Exit(runMain())
}
