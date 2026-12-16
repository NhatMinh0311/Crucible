# syntax=docker/dockerfile:1.10
# Image giao diện. Build trong thư mục gốc kho mã: docker build -f web/Dockerfile .
# (kiểu dữ liệu API sinh từ contracts/ và services/learning/api/ khi build).
FROM node:24.4-alpine AS build
WORKDIR /src
COPY contracts contracts
COPY services/learning/api services/learning/api
COPY web/package.json web/package-lock.json web/
RUN cd web && npm ci --no-audit --no-fund
COPY web web
RUN cd web && npm run build

FROM caddy:2.11.9-alpine
COPY web/docker/Caddyfile /etc/caddy/Caddyfile
COPY --from=build /src/web/dist /srv
USER 1000
EXPOSE 8080
