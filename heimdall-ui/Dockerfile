# syntax=docker/dockerfile:1
# The admin console as static files behind nginx. The API URLs are baked in at build time
# (they also go into the page's Content-Security-Policy), so pass the URLs the browser will use:
#   docker build --build-arg VITE_MANAGEMENT_URL=https://manage.example.com \
#                --build-arg VITE_ANALYTICS_URL=https://analytics.example.com -t heimdall/ui .

FROM node:22-alpine AS build
WORKDIR /src
COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY . .
ARG VITE_MANAGEMENT_URL=http://localhost:8081
ARG VITE_ANALYTICS_URL=http://localhost:8082
ENV VITE_MANAGEMENT_URL=$VITE_MANAGEMENT_URL VITE_ANALYTICS_URL=$VITE_ANALYTICS_URL
RUN npm run build

# Runs as a non-root user and listens on 8080.
FROM nginxinc/nginx-unprivileged:1.29-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /src/dist /usr/share/nginx/html
EXPOSE 8080
