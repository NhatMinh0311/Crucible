# Dịch vụ sao lưu PostgreSQL của cr-server (CR-DOC-04 mục 8; spec 011 FR-008): pg_dump -Fc mỗi giờ cho từng CSDL lên
# SeaweedFS (bucket backups), xoay vòng bản theo giờ và theo ngày, ghi thời điểm thành công cho node-exporter.
FROM postgres:18.6-alpine@sha256:9ba53c7d41ea093baf5c1ba635ba5434c4f979880527d49bb7d9237d3193085b
# gosu của image gốc chỉ dùng cho entrypoint gốc (hạ quyền); image này chạy thẳng bằng postgres nên bỏ (Trivy: Go cũ).
RUN apk add --no-cache minio-client=0.20250813.083541-r9 \
 && rm -f /usr/local/bin/gosu \
 && install -d -o postgres -g postgres /metrics
COPY backup.sh /usr/local/bin/crucible-backup
USER postgres
LABEL org.opencontainers.image.title="crucible-backup" \
      org.opencontainers.image.description="Sao lưu PostgreSQL của Crucible lên SeaweedFS" \
      org.opencontainers.image.licenses="AGPL-3.0-only"
ENTRYPOINT ["/usr/local/bin/crucible-backup"]
