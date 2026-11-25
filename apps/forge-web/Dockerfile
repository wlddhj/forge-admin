FROM node:22-alpine AS node-builder
RUN npm install -g pnpm@11.10.0

ARG NPM_REGISTRY=https://registry.npmmirror.com
RUN pnpm config set registry ${NPM_REGISTRY}

FROM node-builder AS web-builder
WORKDIR /build
# 独立 lockfile 用于 Docker，需和根 workspace 的依赖变更同步。
COPY apps/forge-web/package.json apps/forge-web/pnpm-lock.yaml ./
RUN printf 'allowBuilds:\n  "@parcel/watcher": true\n  core-js: true\n  core-js-pure: true\n  esbuild: true\n  msw: true\n  vue-demi: true\n' > pnpm-workspace.yaml
RUN pnpm install --frozen-lockfile
COPY apps/forge-web/ ./
RUN pnpm exec vite build

FROM node-builder AS screen-builder
WORKDIR /build
COPY apps/forge-screen/package.json apps/forge-screen/pnpm-lock.yaml ./
RUN printf 'allowBuilds:\n  esbuild: true\n  vue-demi: true\n  vue-echarts: true\n' > pnpm-workspace.yaml
RUN pnpm install --frozen-lockfile
COPY apps/forge-screen/ ./
RUN pnpm build

# Stage 2: Production
FROM nginx:alpine

# 复制自定义 Nginx 配置
COPY apps/forge-web/nginx.conf /etc/nginx/conf.d/default.conf

# 复制构建产物
COPY --from=web-builder /build/dist /usr/share/nginx/html
COPY --from=screen-builder /build/dist /usr/share/nginx/html/screen-app

# 添加健康检查
RUN apk add --no-cache curl

# 暴露端口
EXPOSE 80

# 健康检查
HEALTHCHECK --interval=30s --timeout=10s --start-period=5s --retries=3 \
    CMD curl -f http://localhost/ || exit 1

# 启动 Nginx
CMD ["nginx", "-g", "daemon off;"]
