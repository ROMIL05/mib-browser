package data

import _ "embed"

// CompiledMibsGob holds the build-time compiled SMIv1/SMIv2 MIB structural maps
// baked directly into the binary for zero disk I/O at runtime.
//
//go:embed mibs/compiled_mibs.gob
var CompiledMibsGob []byte
