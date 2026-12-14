import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { AuthService } from '../services/auth';
import { SESSION } from '../testing/fixtures';
import { authInterceptor } from './auth-interceptor';

describe('authInterceptor', () => {
  let http: HttpTestingController;
  let client: HttpClient;
  let auth: AuthService;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([authInterceptor])),
        provideHttpClientTesting(),
        provideRouter([]),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    client = TestBed.inject(HttpClient);
    auth = TestBed.inject(AuthService);
    auth.verify('challenge-1', 'TOTP', '123456').subscribe();
    http.expectOne('/api/auth/login/verify').flush(SESSION);
  });

  afterEach(() => http.verify());

  it('adds the access token to API calls', () => {
    client.get('/api/users/me').subscribe();
    expect(http.expectOne('/api/users/me').request.headers.get('Authorization')).toBe('Bearer access-1');
  });

  it('does not send the token to other origins', () => {
    client.get('https://example.com/data').subscribe();
    expect(http.expectOne('https://example.com/data').request.headers.has('Authorization')).toBe(false);
  });

  it('refreshes once and retries when the access token expired', () => {
    let body: unknown;
    client.get('/api/users/me').subscribe((response) => (body = response));

    http.expectOne('/api/users/me').flush({}, { status: 401, statusText: 'Unauthorized' });
    http.expectOne('/api/auth/refresh').flush({ ...SESSION, accessToken: 'access-2' });
    const retry = http.expectOne('/api/users/me');
    expect(retry.request.headers.get('Authorization')).toBe('Bearer access-2');
    retry.flush({ username: 'alice' });

    expect(body).toEqual({ username: 'alice' });
  });

  it('parallel 401s share one refresh', () => {
    client.get('/api/users/me').subscribe();
    client.get('/api/users/me/avatar').subscribe();

    http.expectOne('/api/users/me').flush({}, { status: 401, statusText: 'Unauthorized' });
    http.expectOne('/api/users/me/avatar').flush({}, { status: 401, statusText: 'Unauthorized' });
    http.expectOne('/api/auth/refresh').flush({ ...SESSION, accessToken: 'access-2' });

    http.expectOne('/api/users/me').flush({});
    http.expectOne('/api/users/me/avatar').flush({});
  });

  it('sends the user to /login when the refresh fails', () => {
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    let failed = false;
    client.get('/api/users/me').subscribe({ error: () => (failed = true) });

    http.expectOne('/api/users/me').flush({}, { status: 401, statusText: 'Unauthorized' });
    http.expectOne('/api/auth/refresh').flush({}, { status: 401, statusText: 'Unauthorized' });

    expect(failed).toBe(true);
    expect(navigate).toHaveBeenCalledWith(['/login']);
    expect(auth.isLoggedIn()).toBe(false);
  });

  it('does not refresh for a 401 that is an answer about the request', () => {
    let failed = false;
    client.post('/api/users/me/step-up', { code: '000000' }).subscribe({ error: () => (failed = true) });

    http.expectOne('/api/users/me/step-up').flush({ code: 'invalid_code' }, { status: 401, statusText: 'Unauthorized' });

    expect(failed).toBe(true);
    http.expectNone('/api/auth/refresh');
  });

  it('never retries auth endpoints', () => {
    let failed = false;
    client.post('/api/auth/login', {}).subscribe({ error: () => (failed = true) });

    http.expectOne('/api/auth/login').flush({}, { status: 401, statusText: 'Unauthorized' });

    expect(failed).toBe(true);
    http.expectNone('/api/auth/refresh');
  });
});
