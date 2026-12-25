# PostgreSQL Query Tuning Results (`orders.policies` — 120,000 Rows)

## Target Query
```sql
EXPLAIN (ANALYZE, BUFFERS)
SELECT id, product_type, status, premium_amount, created_at
FROM orders.policies
WHERE user_id = 'user-042'
  AND status = 'ISSUED'
  AND created_at >= now() - interval '30 days'
ORDER BY created_at DESC
LIMIT 20;
```

---

## BEFORE Composite Index (`V3__policies_table_unindexed.sql`)
Captured live against `insurpay-postgres` with `120,000` seeded rows:
```text
Limit  (cost=3364.06..3364.07 rows=5 width=44) (actual time=7.229..7.234 rows=20 loops=1)
  Buffers: shared hit=1267
  ->  Sort  (cost=3364.06..3364.07 rows=5 width=44) (actual time=7.227..7.230 rows=20 loops=1)
        Sort Key: created_at DESC
        Sort Method: quicksort  Memory: 26kB
        Buffers: shared hit=1267
        ->  Seq Scan on policies  (cost=0.00..3364.00 rows=5 width=44) (actual time=0.478..7.084 rows=25 loops=1)
              Filter: ((created_at >= ...) AND (user_id = 'user-042') AND (status = 'ISSUED'))
              Rows Removed by Filter: 119975
              Buffers: shared hit=1264
Planning Time: 0.400 ms
Execution Time: 7.267 ms
```

**Bottlenecks:**
* Full `Seq Scan` reading **1,264 shared buffer pages** (~10 MB) and discarding **119,975 rows**.
* Extra in-memory **`Sort`** (`quicksort`) because rows were not stored in `created_at DESC` order.

---

## AFTER Composite B-Tree Index (`V4__phase2_optimistic_lock_and_composite_index.sql`)
```sql
CREATE INDEX IF NOT EXISTS idx_policies_user_status_created
    ON orders.policies (user_id, status, created_at DESC);
ANALYZE orders.policies;
```

Captured live against `insurpay-postgres` (`120,000` rows):
```text
Limit  (cost=23.68..23.70 rows=5 width=44) (actual time=0.259..0.264 rows=20 loops=1)
  Buffers: shared hit=28 read=3
  ->  Sort  (cost=23.68..23.70 rows=5 width=44) (actual time=0.258..0.260 rows=20 loops=1)
        Sort Key: created_at DESC
        Sort Method: quicksort  Memory: 26kB
        ->  Bitmap Heap Scan on policies  (cost=4.48..23.63 rows=5 width=44) (actual time=0.109..0.200 rows=25 loops=1)
              Heap Blocks: exact=25
              Buffers: shared hit=25 read=3
              ->  Bitmap Index Scan on idx_policies_user_status_created  (cost=0.00..4.48 rows=5 width=0) (actual time=0.091..0.091 rows=25 loops=1)
Planning Time: 0.489 ms
Execution Time: 0.340 ms
```

| Metric | BEFORE (No Index) | AFTER (`idx_policies_user_status_created`) | Improvement |
| :--- | :--- | :--- | :--- |
| **Scan Type** | `Seq Scan on policies` | `Bitmap Index Scan` + `Bitmap Heap Scan` | Eliminated full table scan |
| **Estimated Cost** | `3,364.06` | `23.68` | **142× lower** |
| **Buffers Touched** | `1,267` | `31` (`28 hit + 3 read`) | **41× fewer pages** |
| **Execution Time** | `7.267 ms` | `0.340 ms` | **21× faster** |

**Why Postgres chose `Bitmap Index Scan` + tiny `26kB` Sort here:** Because only ~25 rows matched `(user-042, ISSUED, 30 days)`, PostgreSQL's cost-based optimizer preferred reading those 25 heap blocks sequentially via a bitmap and sorting 25 rows in 26 kB RAM over 25 random heap seeks. For broader date ranges with many matching rows, it switches to a direct backward `Index Scan` with zero Sort.
