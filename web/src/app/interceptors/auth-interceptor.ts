import { HttpErrorResponse, HttpInterceptorFn, HttpRequest } from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { catchError, switchMap, throwError } from 'rxjs';
import { API_CONFIG } from '../config';
import { AuthService } from '../services/auth';

/**
 * Adds the access token to API calls. When a call fails with 401 (the 15-minute token expired),
 * gets a new token once and retries the call. Calls to /api/auth/* are never retried, so a
 * failing refresh cannot loop.
 */
export const authInterceptor: HttpInterceptorFn = (req, next) => {
  if (!req.url.startsWith(API_CONFIG.apiUrl)) {
    return next(req);
  }
  const auth = inject(AuthService);
  const router = inject(Router);
  const withToken = (request: HttpRequest<unknown>) => {
    const token = auth.getToken();
    return token ? request.clone({ setHeaders: { Authorization: `Bearer ${token}` } }) : request;
  };

  return next(withToken(req)).pipe(
    catchError((error: unknown) => {
      const expired = error instanceof HttpErrorResponse && error.status === 401;
      if (!expired || req.url.startsWith(`${API_CONFIG.apiUrl}/auth/`)) {
        return throwError(() => error);
      }
      return auth.refresh().pipe(
        switchMap(() => next(withToken(req))),
        catchError((refreshError: unknown) => {
          router.navigate(['/login']);
          return throwError(() => refreshError);
        }),
      );
    }),
  );
};
