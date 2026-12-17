-- reservation.leadMinutes được chốt vào đặt trước khi tạo (trưởng nhóm chốt 17/12/2026, spec 012): đổi tham số không
-- làm đổi khung giữ chỗ của đặt trước đã tạo. Đặt trước có sẵn nhận 15, giá trị mặc định hiện hành của tham số; sau đó
-- bỏ mặc định để lần chèn quên cột báo lỗi thay vì âm thầm nhận 15.
ALTER TABLE reservations ADD COLUMN lead_minutes integer NOT NULL DEFAULT 15
    CHECK (lead_minutes BETWEEN 5 AND 60);
ALTER TABLE reservations ALTER COLUMN lead_minutes DROP DEFAULT;
