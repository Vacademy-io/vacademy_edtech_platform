-- Weekly classes that keep going: an institute can switch on LIVE_SESSION_SETTING.autoExtendEnabled,
-- and a job then keeps every running weekly class scheduled some months ahead.
-- FALSE = this class really ends on its last date. NULL (every existing class) follows the institute.
ALTER TABLE live_session
    ADD COLUMN IF NOT EXISTS auto_extend BOOLEAN;
