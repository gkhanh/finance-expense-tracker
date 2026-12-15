# syntax=docker/dockerfile:1
# Finance Tracker web app: Angular build served by Nginx, which also routes /api to the services.

# ---- Build ----
FROM node:24-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
# npm ci installs exactly what package-lock.json says (reproducible builds).
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY . .
RUN npm run build

# ---- Serve ----
FROM nginx:1.30-alpine
COPY --from=build /app/dist/finance_tracker_client/browser /usr/share/nginx/html
# The image's entrypoint fills in EDGE_* and writes conf.d/default.conf at start.
COPY nginx/default.conf.template /etc/nginx/templates/default.conf.template
ENV NGINX_ENVSUBST_FILTER=^EDGE_ EDGE_API_RATE=20 EDGE_SIGNIN_RATE=5
COPY nginx/*.inc /etc/nginx/snippets/
EXPOSE 80
