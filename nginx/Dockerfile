# syntax=docker/dockerfile:1.7
# 打包模式：把 Vue 前端构建进 Nginx 镜像，由 Nginx 托管静态资源并代理 /api、/ws。
# 开发模式仍使用 Vite（scripts/dev.sh up，默认不启动本镜像）。
FROM node:22-alpine AS frontend-build
WORKDIR /web
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ ./
RUN npm run build

FROM nginx:1.27-alpine
COPY --from=frontend-build /web/dist/ /usr/share/nginx/html/
# 默认模板打进镜像，脱离 compose 挂载时也能工作；本地 compose 仍挂载 ./nginx/templates 便于热改配置。
COPY nginx/templates/ /etc/nginx/templates/
EXPOSE 80
