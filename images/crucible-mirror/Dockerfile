# Máy chủ gói nội bộ cho phiên network: mirror (CR-MOD-M1 mục 3.2; CR-DOC-04 mục 3). Chỉ phục vụ các kho khai báo
# trong acng.conf, không chuyển tiếp CONNECT (CR-DOC-05 T3, I11). Chạy trên cr-lab bằng runtime runsc.
FROM debian:trixie-slim@sha256:8aa5a7bf5a1955bddbe7d74fcdd0b91ab30e74362a8b73af672b0481b35b44a0
RUN apt-get update \
 && apt-get install -y --no-install-recommends apt-cacher-ng=3.7.5-1 \
 && rm -rf /var/lib/apt/lists/*
COPY acng.conf /etc/apt-cacher-ng/acng.conf
USER apt-cacher-ng
EXPOSE 3142
LABEL org.opencontainers.image.title="crucible-mirror" \
      org.opencontainers.image.description="Máy chủ gói nội bộ của phiên Crucible (apt-cacher-ng, chỉ kho đã khai báo)" \
      org.opencontainers.image.licenses="AGPL-3.0-only"
CMD ["/usr/sbin/apt-cacher-ng", "-c", "/etc/apt-cacher-ng", "ForeGround=1"]
