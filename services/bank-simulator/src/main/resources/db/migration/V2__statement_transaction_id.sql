-- The bank's own id of each movement: the deposit's transaction id or the payout id. Without it a
-- statement line for a deposit only named the account number, so two equal deposits could not be
-- told apart by reconciliation. NULL for deposit lines written before this migration.
ALTER TABLE statement_lines ADD COLUMN transaction_id UUID;

UPDATE statement_lines l SET transaction_id = p.id
FROM payouts p WHERE l.direction = 'DEBIT' AND p.reference = l.reference;
