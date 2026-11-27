package snmp

import (
	"fmt"
	"sort"
	"strconv"
	"strings"

	"snmp-engine/internal/domain/model"
)

// TableMibResolver decouples SNMP table reconstruction from concrete MIB store implementations.
type TableMibResolver interface {
	LookupOID(oid string) (*model.MibLookupResult, bool)
	LookupByName(symbol string) (*model.MibLookupResult, bool)
}

// GetTable walks a table/entry OID and pivots flat varbinds into columns and index-keyed rows.
func (s *SnmpService) GetTable(
	target *model.SnmpTarget,
	tableOidOrName string,
	timeoutMs, retries int,
	resolver TableMibResolver,
	enrichFn func([]model.SnmpMetric) []model.SnmpMetric,
) (*model.TableResult, *model.SnmpError) {
	trimmed := strings.TrimPrefix(strings.TrimSpace(tableOidOrName), ".")
	if trimmed == "" {
		return nil, &model.SnmpError{
			Code:    model.ErrInvalidRequest,
			Message: "A table OID or symbol name is required for SNMP_TABLE",
		}
	}

	tableOID := trimmed
	tableName := ""
	entryOID := ""

	if !isNumericOidString(trimmed) {
		if resolver == nil {
			return nil, &model.SnmpError{
				Code:    model.ErrInvalidRequest,
				Message: fmt.Sprintf("Cannot resolve table symbol '%s' without MIB resolver", trimmed),
			}
		}
		res, ok := resolver.LookupByName(trimmed)
		if !ok || res.Node == nil {
			return nil, &model.SnmpError{
				Code:    model.ErrNoSuchName,
				Message: fmt.Sprintf("Unknown MIB table symbol '%s'", trimmed),
			}
		}
		tableOID = res.MatchedOID
		tableName = res.Node.Name
	} else if resolver != nil {
		if res, ok := resolver.LookupOID(trimmed); ok && res.Node != nil && res.MatchedOID == trimmed {
			tableName = res.Node.Name
		}
	}

	// If this OID is a conceptual table whose sole child is an Entry (e.g. ifTable -> ifEntry), note entryOID
	if resolver != nil {
		if res, ok := resolver.LookupOID(tableOID); ok && res.Node != nil {
			switch res.Node.Kind {
			case "table":
				if len(res.Node.Children) == 1 {
					entryOID = res.Node.Children[0]
				}
			case "row":
				entryOID = tableOID
			}
		}
	}

	metrics, snmpErr := s.Walk(target, tableOID, timeoutMs, retries)
	if snmpErr != nil {
		return nil, snmpErr
	}
	if enrichFn != nil {
		metrics = enrichFn(metrics)
	}

	return pivotMetricsToTable(tableOID, tableName, entryOID, metrics, resolver), nil
}

func pivotMetricsToTable(
	tableOID, tableName, entryOID string,
	metrics []model.SnmpMetric,
	resolver TableMibResolver,
) *model.TableResult {
	colMap := make(map[string]model.TableColumn)
	rowMap := make(map[string]*model.TableRow)
	effectiveEntry := entryOID

	// Fallback entry prefix detection for custom/unknown MIB tables without embedded definition
	if effectiveEntry == "" && len(metrics) > 0 {
		effectiveEntry = inferEntryPrefix(tableOID, metrics[0].OID)
	}

	for _, m := range metrics {
		colOID, colName, syntax, access, rowIdx := classifyTableMetric(m, tableOID, effectiveEntry, resolver)
		if colOID == "" || rowIdx == "" {
			continue
		}

		if existing, ok := colMap[colOID]; !ok {
			colMap[colOID] = model.TableColumn{
				OID:    colOID,
				Name:   colName,
				Syntax: syntax,
				Access: access,
			}
		} else {
			colName = existing.Name
		}

		row, ok := rowMap[rowIdx]
		if !ok {
			row = &model.TableRow{
				Index: rowIdx,
				Cells: make(map[string]model.TableCell),
			}
			rowMap[rowIdx] = row
		}

		row.Cells[colName] = model.TableCell{
			OID:            m.OID,
			Type:           m.Type,
			Value:          m.Value,
			FormattedValue: m.FormattedValue,
		}
	}

	columns := make([]model.TableColumn, 0, len(colMap))
	for _, col := range colMap {
		columns = append(columns, col)
	}
	sort.Slice(columns, func(i, j int) bool {
		return compareOidParts(columns[i].OID, columns[j].OID) < 0
	})

	rows := make([]model.TableRow, 0, len(rowMap))
	for _, r := range rowMap {
		rows = append(rows, *r)
	}
	sort.Slice(rows, func(i, j int) bool {
		return compareOidParts(rows[i].Index, rows[j].Index) < 0
	})

	return &model.TableResult{
		TableOID:    tableOID,
		TableName:   tableName,
		EntryOID:    effectiveEntry,
		Columns:     columns,
		Rows:        rows,
		ColumnCount: len(columns),
		RowCount:    len(rows),
	}
}

func classifyTableMetric(
	m model.SnmpMetric,
	tableOID, entryOID string,
	resolver TableMibResolver,
) (colOID, colName, syntax, access, rowIdx string) {
	if resolver != nil {
		if res, ok := resolver.LookupOID(m.OID); ok && res.Node != nil && res.Suffix != "" {
			// Ensure matched node is actually a column below tableOID (not tableOID/entryOID itself)
			if len(res.MatchedOID) > len(tableOID) && strings.HasPrefix(res.MatchedOID, tableOID+".") {
				return res.MatchedOID, res.Node.Name, res.Node.Syntax, res.Node.Access, res.Suffix
			}
		}
	}

	prefix := entryOID
	if prefix == "" || !strings.HasPrefix(m.OID, prefix+".") {
		prefix = tableOID
	}
	if !strings.HasPrefix(m.OID, prefix+".") {
		return "", "", "", "", ""
	}

	remainder := strings.TrimPrefix(m.OID, prefix+".")
	dot := strings.IndexByte(remainder, '.')
	if dot <= 0 || dot >= len(remainder)-1 {
		return "", "", "", "", ""
	}

	colArc := remainder[:dot]
	rowIdx = remainder[dot+1:]
	colOID = prefix + "." + colArc
	colName = "col_" + colArc
	return colOID, colName, "", "", rowIdx
}

func inferEntryPrefix(tableOID, sampleMetricOID string) string {
	if !strings.HasPrefix(sampleMetricOID, tableOID+".") {
		return tableOID
	}
	rest := strings.TrimPrefix(sampleMetricOID, tableOID+".")
	parts := strings.Split(rest, ".")
	// Typical SMI table layout: <tableOID>.1 (entry).<colArc>.<index...>
	if len(parts) >= 3 && parts[0] == "1" {
		return tableOID + ".1"
	}
	return tableOID
}

func isNumericOidString(s string) bool {
	if s == "" {
		return false
	}
	for i := 0; i < len(s); i++ {
		c := s[i]
		if (c < '0' || c > '9') && c != '.' {
			return false
		}
	}
	return true
}

func compareOidParts(a, b string) int {
	pa := strings.Split(strings.TrimPrefix(a, "."), ".")
	pb := strings.Split(strings.TrimPrefix(b, "."), ".")
	n := len(pa)
	if len(pb) < n {
		n = len(pb)
	}
	for i := 0; i < n; i++ {
		va, errA := strconv.ParseUint(pa[i], 10, 64)
		vb, errB := strconv.ParseUint(pb[i], 10, 64)
		if errA != nil || errB != nil {
			if pa[i] != pb[i] {
				if pa[i] < pb[i] {
					return -1
				}
				return 1
			}
			continue
		}
		if va != vb {
			if va < vb {
				return -1
			}
			return 1
		}
	}
	if len(pa) < len(pb) {
		return -1
	}
	if len(pa) > len(pb) {
		return 1
	}
	return 0
}
