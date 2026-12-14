import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { SocialAuthService } from '@abacritt/angularx-social-login';
import { authInterceptor } from '../../interceptors/auth-interceptor';
import { TokenService } from '../../services/token';
import { WithdrawComponent } from './withdraw';

describe('WithdrawComponent', () => {
  let fixture: ComponentFixture<WithdrawComponent>;
  let component: WithdrawComponent;
  let http: HttpTestingController;

  const ACCEPTED = {
    id: 'w1', status: 'REQUESTED', amount: 15_000_000, currency: 'VND', beneficiaryAccount: '123456789',
    beneficiaryName: 'TRAN THI B', failureReason: null, createdAt: '2026-12-14T10:00:00Z',
    updatedAt: '2026-12-14T10:00:00Z', balance: 5_000_000,
  };

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [WithdrawComponent],
      providers: [
        provideHttpClient(withInterceptors([authInterceptor])),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: SocialAuthService, useValue: { signOut: () => Promise.resolve() } },
      ],
    }).compileComponents();

    TestBed.inject(TokenService).saveToken('access-1');
    fixture = TestBed.createComponent(WithdrawComponent);
    component = fixture.componentInstance;
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    http.expectOne('/api/withdrawals').flush([]);
  });

  function fill(amount = 15_000_000): void {
    component.amount = amount;
    component.beneficiaryAccount = ' 123456789 ';
    component.beneficiaryName = 'TRAN THI B';
    component.changed();
  }

  it('sends the withdrawal with an Idempotency-Key', () => {
    fill(200_000);
    component.submit();

    const req = http.expectOne((r) => r.method === 'POST' && r.url === '/api/withdrawals');
    expect(req.request.body).toEqual({ amount: 200_000, beneficiaryAccount: '123456789', beneficiaryName: 'TRAN THI B' });
    expect(req.request.headers.get('Idempotency-Key')).toBeTruthy();
    req.flush({ ...ACCEPTED, amount: 200_000 }, { status: 202, statusText: 'Accepted' });
    http.expectOne('/api/withdrawals').flush([]);

    expect(component.done?.amount).toBe(200_000);
    expect(component.amount).toBeNull();
  });

  it('asks for a code when step-up is required, then retries with the same key and the new token', () => {
    fill();
    component.submit();
    const first = http.expectOne((r) => r.method === 'POST' && r.url === '/api/withdrawals');
    const key = first.request.headers.get('Idempotency-Key');
    first.flush({ code: 'step_up_required' }, { status: 403, statusText: 'Forbidden' });
    expect(component.needsStepUp).toBe(true);

    component.code = '123456';
    component.confirmStepUp();
    const stepUp = http.expectOne('/api/users/me/step-up');
    expect(stepUp.request.body).toEqual({ code: '123456' });
    stepUp.flush({ accessToken: 'access-2', expiresIn: 900 });

    const retry = http.expectOne((r) => r.method === 'POST' && r.url === '/api/withdrawals');
    expect(retry.request.headers.get('Idempotency-Key')).toBe(key);
    expect(retry.request.headers.get('Authorization')).toBe('Bearer access-2');
    retry.flush(ACCEPTED, { status: 202, statusText: 'Accepted' });
    http.expectOne('/api/withdrawals').flush([ACCEPTED]);

    expect(component.needsStepUp).toBe(false);
    expect(component.done?.balance).toBe(5_000_000);
  });

  it('shows a wrong code without refreshing the session', () => {
    fill();
    component.submit();
    http.expectOne((r) => r.method === 'POST' && r.url === '/api/withdrawals')
      .flush({ code: 'step_up_required' }, { status: 403, statusText: 'Forbidden' });

    component.code = '000000';
    component.confirmStepUp();
    http.expectOne('/api/users/me/step-up').flush({ code: 'invalid_code' }, { status: 401, statusText: 'Unauthorized' });

    http.expectNone('/api/auth/refresh');
    expect(component.error).toContain('code is not correct');
    expect(component.needsStepUp).toBe(true);
  });

  it('explains a business error', () => {
    fill(200_000);
    component.submit();
    http.expectOne((r) => r.method === 'POST' && r.url === '/api/withdrawals')
      .flush({ code: 'insufficient_funds' }, { status: 422, statusText: 'Unprocessable Content' });

    expect(component.error).toBe('Your balance is too low for this withdrawal.');
  });
});
