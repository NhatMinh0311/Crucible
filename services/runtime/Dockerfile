# syntax=docker/dockerfile:1.10
# Image runtime-api. Trên môi trường chuẩn dịch vụ điều khiển Docker Engine của máy phiên qua DOCKER_HOST=ssh:// bằng
# lệnh ssh của hệ thống, nên image có openssh-client và chạy bằng người dùng app (uid 10001); khóa, cấu hình ssh gắn vào
# /home/app/.ssh (deploy/compose.yaml). Môi trường phát triển dùng socket Docker của máy nên chạy bằng root
# (dev/compose.yaml).
# Phiên bản Go khớp dòng toolchain của go.mod.
FROM golang:1.26.12-alpine AS build
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY . .
RUN CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o /out/runtime-api ./cmd/runtime-api

FROM alpine:3.22
# apk upgrade: image alpine:3.22 trên Docker Hub có thể chậm hơn bản vá trong kho gói (Trivy 17/12/2026: busybox,
# libcrypto3).
RUN apk upgrade --no-cache && apk add --no-cache openssh-client ca-certificates \
    && adduser -D -u 10001 -h /home/app app
COPY --from=build /out/runtime-api /runtime-api
USER 10001
EXPOSE 8081
ENTRYPOINT ["/runtime-api"]
