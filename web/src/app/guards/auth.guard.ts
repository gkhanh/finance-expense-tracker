import { inject } from '@angular/core';
import { CanActivateFn, Router, UrlTree } from '@angular/router';
import { Observable, catchError, map, of } from 'rxjs';
import { AuthService } from '../services/auth';

/**
 * Guards only choose which page to show. Every API call is checked again on the server, which is
 * what actually protects the data.
 */
function signedIn(allowed: (auth: AuthService) => boolean): CanActivateFn {
  return (): true | UrlTree | Observable<true | UrlTree> => {
    const auth = inject(AuthService);
    const router = inject(Router);
    const decide = () => allowed(auth) || router.createUrlTree([auth.homePage()]);
    if (auth.isLoggedIn()) {
      return decide();
    }
    // Without a token in memory, try the refresh cookie before sending to /login.
    return auth.refresh().pipe(
      map(decide),
      catchError(() => of(router.createUrlTree(['/login']))),
    );
  };
}

/** Pages for every signed-in user. */
export const authGuard = signedIn(() => true);

/** Tracking and wallet pages. Staff accounts have neither. */
export const customerGuard = signedIn((auth) => !auth.isStaff());

/** Back office pages. */
export const staffGuard = signedIn((auth) => auth.isStaff());

/** Who did what, and security events. */
export const adminGuard = signedIn((auth) => auth.isAdmin());

/** Login, register and reset pages: a signed-in user goes straight to their first page. */
export const guestGuard: CanActivateFn = () => {
  const auth = inject(AuthService);
  return auth.isLoggedIn() ? inject(Router).createUrlTree([auth.homePage()]) : true;
};
