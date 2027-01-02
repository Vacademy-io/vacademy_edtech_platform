-- Loans can now be turned down from the admin Claims & Loans screen; keep why.
ALTER TABLE hr_employee_loan ADD COLUMN IF NOT EXISTS rejection_reason TEXT;
