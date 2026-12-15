# Settings for every request forwarded to a service.
proxy_http_version 1.1;
# Empty, or Nginx sends "close" and the connection cannot be used again.
proxy_set_header Connection "";
proxy_set_header Host $host;
# This Nginx is the first hop: overwrite (never append to) X-Forwarded-For, so a client cannot
# pretend to be someone else and dodge the per-IP rate limits.
proxy_set_header X-Real-IP $remote_addr;
proxy_set_header X-Forwarded-For $remote_addr;
proxy_set_header X-Forwarded-Proto $scheme;
proxy_set_header X-Request-Id $request_id_out;
proxy_connect_timeout 5s;
proxy_read_timeout 30s;
