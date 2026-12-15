# Web app

Angular 21 single-page app, served by Nginx, which is also the only public entry to the services
(`nginx/`). The access token lives in memory, the refresh token in an HttpOnly cookie.

| Folder in `src/app` | Holds |
|---|---|
| `components/` | One folder per page; `admin/` is loaded only for staff |
| `services/` | One service per API: `auth`, `banking.service`, `notification.service`, `admin.service` |
| `interceptors/` | Adds the token; refreshes it once on a 401 |
| `guards/` | Who may open which page |
| `testing/` | Shared test data |

```bash
npm ci
npx ng test --watch=false
npx ng serve            # http://localhost:4200, needs the stack on localhost:8080
```

Money requests create their `Idempotency-Key` here and keep it for every retry of the same action.
