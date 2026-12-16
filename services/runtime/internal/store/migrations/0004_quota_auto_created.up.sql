-- Tài khoản hạn mức do runtime-api tự tạo khi phiên hoặc đặt trước dùng tài khoản chưa có (spec 006 FR-009). Scope
-- runtime.quota.write được chuyển tài khoản tự tạo thành tài khoản con; tài khoản gốc do ADMIN đặt thì không (BR-M1.21,
-- quyết định 16/12/2026). Ghi qua putQuotaAccount bỏ đánh dấu.
ALTER TABLE quota_accounts ADD COLUMN auto_created boolean NOT NULL DEFAULT false;
