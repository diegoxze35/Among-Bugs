# Clona el frontend en build time (EC2 solo necesita el repo Among-Bugs)
FROM node:22-slim AS frontend-build

RUN apt-get update && apt-get install -y git \
  && rm -rf /var/lib/apt/lists/*

ARG FRONTEND_GIT_URL=https://github.com/Manuel32Aguirre/Among-Bugs-Frontend.git
ARG FRONTEND_GIT_REF=master
ARG API_BASE_URL=/api
# Cambia este valor (ej. fecha o commit) para forzar rebuild del front sin --no-cache
ARG FRONTEND_CACHE_BUST=1

RUN echo "frontend cache bust: ${FRONTEND_CACHE_BUST}" \
  && git clone --depth 1 --branch "${FRONTEND_GIT_REF}" "${FRONTEND_GIT_URL}" /frontend

WORKDIR /frontend

RUN npm ci \
  && API_BASE_URL="${API_BASE_URL}" node scripts/generate-env.mjs --production \
  && npm run build

FROM nginx:1.27-alpine

COPY nginx/among-bugs.docker.conf /etc/nginx/conf.d/default.conf
COPY --from=frontend-build /frontend/dist/among-bugs-frontend/browser /usr/share/nginx/html

EXPOSE 80
