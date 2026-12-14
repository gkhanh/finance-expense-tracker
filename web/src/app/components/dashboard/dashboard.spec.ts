import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { SocialAuthService } from '@abacritt/angularx-social-login';
import { SESSION } from '../../testing/fixtures';
import { DashboardComponent } from './dashboard';

describe('DashboardComponent', () => {
  let fixture: ComponentFixture<DashboardComponent>;
  let http: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [DashboardComponent],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        // Google sign-in needs Google's SDK in a real browser; unit tests use a stub.
        { provide: SocialAuthService, useValue: { signOut: () => Promise.resolve() } },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(DashboardComponent);
    http = TestBed.inject(HttpTestingController);
  });

  function text(): string {
    return (fixture.nativeElement as HTMLElement).textContent ?? '';
  }

  async function render(): Promise<void> {
    await fixture.whenStable();
    fixture.detectChanges();
  }

  it('shows the profile, the balance and the recent activity', async () => {
    fixture.detectChanges();
    http.expectOne('/api/users/me').flush(SESSION.user);
    http.expectOne('/api/accounts/me').flush({ id: 'w1', currency: 'VND', balance: 1_250_000, status: 'ACTIVE' });
    http.expectOne('/api/sandbox').flush({ enabled: true, maxTopUp: 100_000_000, currency: 'VND' });
    http.expectOne((req) => req.url === '/api/transactions' && req.params.get('limit') === '5').flush({
      items: [{ id: 't1', entryId: 'e1', type: 'P2P_TRANSFER', referenceId: 'r1', amount: -50_000, balanceAfter: 1_250_000,
        currency: 'VND', description: 'To @bob · lunch', createdAt: '2026-12-14T10:00:00Z' }],
      nextCursor: null,
    });
    await render();

    expect(text()).toContain('Hello, alice');
    expect(text()).toContain('alice@example.com');
    expect(text().replace(/\s/g, ' ')).toMatch(/1\.250\.000\s₫/);
    expect(text()).toContain('To @bob · lunch');
    expect(text()).toContain('demo money');
  });

  it('says the account is being set up while the wallet does not exist yet', async () => {
    fixture.detectChanges();
    http.expectOne('/api/users/me').flush(SESSION.user);
    http.expectOne('/api/accounts/me').flush({ code: 'account_not_ready' }, { status: 404, statusText: 'Not Found' });
    http.expectOne('/api/sandbox').flush({}, { status: 404, statusText: 'Not Found' });
    await render();

    expect(text()).toContain('being set up');
    expect(text()).not.toContain('demo money');
  });

  it('adds demo money with an Idempotency-Key and reloads the balance', async () => {
    fixture.detectChanges();
    http.expectOne('/api/users/me').flush(SESSION.user);
    http.expectOne('/api/accounts/me').flush({ id: 'w1', currency: 'VND', balance: 0, status: 'ACTIVE' });
    http.expectOne('/api/sandbox').flush({ enabled: true, maxTopUp: 100_000_000, currency: 'VND' });
    http.expectOne((req) => req.url === '/api/transactions').flush({ items: [], nextCursor: null });

    fixture.componentInstance.addDemoMoney();
    const topUp = http.expectOne('/api/sandbox/top-up');
    expect(topUp.request.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
    expect(topUp.request.body).toEqual({ amount: 1_000_000 });
    topUp.flush({ id: 'x', amount: 1_000_000, balance: 1_000_000 }, { status: 201, statusText: 'Created' });
    http.expectOne('/api/accounts/me').flush({ id: 'w1', currency: 'VND', balance: 1_000_000, status: 'ACTIVE' });
    http.expectOne((req) => req.url === '/api/transactions').flush({ items: [], nextCursor: null });
    await render();

    expect(fixture.componentInstance.account?.balance).toBe(1_000_000);
  });
});
