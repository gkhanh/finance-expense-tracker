import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { SESSION } from '../testing/fixtures';
import { adminGuard, authGuard, customerGuard, guestGuard, staffGuard } from './auth.guard';

@Component({ template: '' })
class Page {}

describe('route guards', () => {
  let http: HttpTestingController;
  let router: Router;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([
          { path: 'login', component: Page, canActivate: [guestGuard] },
          { path: 'dashboard', component: Page, canActivate: [customerGuard] },
          { path: 'settings', component: Page, canActivate: [authGuard] },
          { path: 'admin/operations', component: Page, canActivate: [staffGuard] },
          { path: 'admin/activity', component: Page, canActivate: [adminGuard] },
        ]),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    router = TestBed.inject(Router);
  });

  /** Opens a page like after a reload: nothing in memory, only the refresh cookie. */
  async function open(path: string, role: string | null): Promise<string> {
    const navigation = router.navigateByUrl(path);
    await new Promise((resolve) => setTimeout(resolve)); // the router runs its guards asynchronously
    for (const request of http.match('/api/auth/refresh')) {
      if (role) {
        request.flush({ ...SESSION, user: { ...SESSION.user, role } });
      } else {
        request.flush(null, { status: 401, statusText: 'Unauthorized' });
      }
    }
    await navigation;
    return router.url;
  }

  it('sends a visitor without a session to the login page', async () => {
    expect(await open('/dashboard', null)).toBe('/login');
  });

  it('keeps customers out of the back office', async () => {
    expect(await open('/admin/operations', 'CUSTOMER')).toBe('/dashboard');
  });

  it('sends staff to their own pages', async () => {
    expect(await open('/dashboard', 'FINANCE')).toBe('/admin/operations');
    expect(await open('/settings', 'FINANCE')).toBe('/settings');
    expect(await open('/login', 'FINANCE')).toBe('/admin/operations');
  });

  it('shows the activity log to admins only', async () => {
    expect(await open('/admin/activity', 'FINANCE')).toBe('/admin/operations');
  });

  it('lets an admin see the activity log', async () => {
    expect(await open('/admin/activity', 'ADMIN')).toBe('/admin/activity');
  });
});
