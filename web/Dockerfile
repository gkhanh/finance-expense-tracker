# syntax=docker/dockerfile:1
# Finance Tracker web app: Angular build served by Nginx, which also routes /api to the services.

# ---- Build ----
# On the builder's own processor: the result is plain files for any server.
FROM --platform=$BUILDPLATFORM node:24-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
# npm ci installs exactly what package-lock.json says (reproducible builds).
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY . .
RUN npm run build

# ---- Serve ----
FROM nginx:1.30-alpine
COPY --from=build /app/dist/finance_tracker_client/browser /usr/share/nginx/html
COPY nginx/default.conf /etc/nginx/conf.d/default.conf
COPY nginx/*.inc /etc/nginx/snippets/
EXPOSE 80
