-- Is the money right? Run on the "core" database. Every query must return no rows.
-- Used by restore-drill.sh; by hand: docs/runbooks/ledger-checks.md.

-- 1. An entry whose postings do not sum to zero, or that has fewer than two.
SELECT 'unbalanced entry' AS problem, e.id::text AS id, COALESCE(SUM(p.amount), 0)::text AS detail
FROM journal_entries e LEFT JOIN postings p ON p.entry_id = e.id
GROUP BY e.id HAVING COUNT(p.id) < 2 OR SUM(p.amount) <> 0;

-- 2. A wallet whose stored balance is not what its postings say (credits are negative).
SELECT 'wrong balance' AS problem, a.id::text AS id,
       a.balance || ' stored, ' || -COALESCE(SUM(p.amount), 0) || ' in postings' AS detail
FROM accounts a LEFT JOIN postings p ON p.account_id = a.id
WHERE a.type = 'CUSTOMER_WALLET'
GROUP BY a.id, a.balance HAVING a.balance <> -COALESCE(SUM(p.amount), 0);

-- 3. Money in transit that is not explained by withdrawals under way.
SELECT 'in transit' AS problem, '' AS id, ledger || ' in the ledger, ' || open || ' in open withdrawals' AS detail
FROM (SELECT (SELECT -COALESCE(SUM(p.amount), 0) FROM postings p JOIN accounts a ON a.id = p.account_id
              WHERE a.type = 'WITHDRAWALS_IN_TRANSIT') AS ledger,
             (SELECT COALESCE(SUM(amount), 0) FROM withdrawals WHERE status IN ('REQUESTED', 'SENT')) AS open) t
WHERE ledger <> open;

-- 4. A transfer, deposit or finished withdrawal without its entry.
SELECT 'transfer without entry' AS problem, t.id::text AS id, t.amount::text AS detail
FROM transfers t LEFT JOIN journal_entries e ON e.id = t.journal_entry_id WHERE e.id IS NULL;
SELECT 'withdrawal without entry' AS problem, w.id::text AS id, w.status AS detail
FROM withdrawals w LEFT JOIN journal_entries e ON e.reference_id = w.id
    AND e.type = CASE w.status WHEN 'COMPLETED' THEN 'WITHDRAWAL_SETTLED' ELSE 'WITHDRAWAL_REVERSED' END
WHERE w.status IN ('COMPLETED', 'FAILED') AND e.id IS NULL;
