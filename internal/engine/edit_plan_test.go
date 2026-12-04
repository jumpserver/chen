package engine

import (
	"strings"
	"testing"

	"github.com/jumpserver/chen/internal/sqlservice"
)

// queryResultFixture is a two-row query result whose source is proven to be
// a single table with a one-column primary key (column 0).
func queryResultFixture(mode string) (*Result, *editResolved) {
	columns := []sqlservice.EditColumn{
		{Name: "id", DataType: "INT", Supported: true, PrimaryKey: true, Identity: true},
		{Name: "name", DataType: "VARCHAR", Supported: true, Nullable: true},
	}
	r := &Result{
		ID:       "result_1",
		original: [][]any{{"1", "a"}, {"2", "b"}},
		rowRefs:  []string{"r1", "r2"},
	}
	x := &editResolved{
		view: editMetadataView{Mode: mode, Columns: []editColumnView{
			{Index: 0, Name: "id", PrimaryKey: true},
			{Index: 1, Name: "name", Nullable: true, Editable: true, Insertable: true},
		}},
		table:   sqlservice.EditTable{Table: "items", Columns: columns, PrimaryKey: []string{"id"}},
		columns: columns,
		pk:      0,
	}
	return r, x
}

func TestBuildEditPlanDeletesFromQueryResult(t *testing.T) {
	r, x := queryResultFixture("query")
	req := editPreviewRequest{Changes: []editChange{{Op: "delete", RowRef: "r2"}}}
	p, err := buildEditPlan("mysql", "console_1", r, x, req)
	if err != nil {
		t.Fatalf("delete from a query result: %v", err)
	}
	if p.deletes != 1 || len(p.commands) != 1 {
		t.Fatalf("deletes = %d, commands = %d, want 1 and 1", p.deletes, len(p.commands))
	}
	cmd := p.commands[0]
	if !strings.HasPrefix(cmd.sql, "DELETE FROM `items` WHERE ") || len(cmd.args) != 1 || cmd.args[0] != "2" {
		t.Fatalf("sql = %q, args = %v", cmd.sql, cmd.args)
	}
}

func TestBuildEditPlanInsertIntoQueryResult(t *testing.T) {
	name := "c"
	req := editPreviewRequest{Changes: []editChange{{Op: "insert", Values: map[string]*string{"1": &name}}}}

	r, x := queryResultFixture("query")
	if _, err := buildEditPlan("mysql", "console_1", r, x, req); err == nil {
		t.Fatal("insert into a query result without every table column was accepted")
	}

	x.complete = true // SELECT * of the table
	p, err := buildEditPlan("mysql", "console_1", r, x, req)
	if err != nil {
		t.Fatalf("insert into a complete query result: %v", err)
	}
	if p.inserts != 1 || p.commands[0].sql != "INSERT INTO `items` (`name`) VALUES (?)" {
		t.Fatalf("inserts = %d, sql = %q", p.inserts, p.commands[0].sql)
	}
}

func TestBuildEditPlanRejectsUnknownRowRef(t *testing.T) {
	r, x := queryResultFixture("query")
	req := editPreviewRequest{Changes: []editChange{{Op: "delete", RowRef: "missing"}}}
	if _, err := buildEditPlan("mysql", "console_1", r, x, req); err == nil {
		t.Fatal("delete with an unknown row reference was accepted")
	}
}
