# Contract: Table model and Markdown report

## Table model (`table.xmi`, written by `results2table.etl`)

Conforms to `inputs/Table.ecore` (packages `PrimitiveTypes`, `Table`; the runner fills the empty
`nsURI` with the package name in memory, research R-3). One `Table` root:

| Row | Cell 1 | Cell 2 | Cell 3 | Cell 4 |
|---|---|---|---|---|
| 0 (header) | `Station` | `Utilization` | `Throughput` | `Response time` |
| 1…n | server name | `meanValue` of aggregate `Utilization` | `meanValue` of aggregate `Throughput` | `meanValue` of aggregate `Response Time` |

- Rows 1…n follow the order of the `Server`s in the PMIF model (FR-019); one row per server.
- Cell contents are the JMT strings unchanged (no rounding in the model).
- `results2table` fails naming the server and measure type if a value is missing.

## Report (`report.md`, written by `src/aml2pmif/report.py`)

Exact layout (FR-020, research R-8); `<…>` are filled in, everything else is literal:

```markdown
# Performance report

- Plant model: `<plant file base name, e.g. ppu.aml>`
- Seed: <seed>
- Units: time in seconds (s); throughput in jobs per second (jobs/s); utilization as a fraction in [0, 1]
- Values: JMT 1.5.0 simulation, per-station means aggregated over all classes; response time per visit

| Station | Utilization | Throughput | Response time |
|---|---:|---:|---:|
| Stack | 0.2003 | 0.0501 | 4.9876 |
| … | … | … | … |
```

- Header cells are taken from row 0 of the Table model; data rows in the same order.
- Every number is formatted with `f"{float(content):.4f}"`; a non-numeric cell fails the
  `table2report` step naming the row and column.
- The file ends with a single newline; no timestamps or absolute paths (SC-003).
- The example numbers above are illustrative, not expected values.
