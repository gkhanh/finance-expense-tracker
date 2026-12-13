/**
 * The API is always reached on the same origin as the app: through Nginx in Docker and in
 * production, and through the dev-server proxy (proxy.conf.json) with `ng serve`. Same origin
 * means no CORS, and the refresh cookie (SameSite=Strict) is sent by the browser.
 */
export const API_CONFIG = {
  apiUrl: '/api',
};
