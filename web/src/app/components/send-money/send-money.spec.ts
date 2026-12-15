import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { SocialAuthService } from '@abacritt/angularx-social-login';
import { SendMoneyComponent } from './send-money';

describe('SendMoneyComponent', () => {
  let fixture: ComponentFixture<SendMoneyComponent>;
  let component: SendMoneyComponent;
  let http: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [SendMoneyComponent],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: SocialAuthService, useValue: { signOut: () => Promise.resolve() } },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(SendMoneyComponent);
    component = fixture.componentInstance;
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
  });

  function fill(): void {
    component.toUsername = ' bob ';
    component.amount = 30_000;
    component.note = 'lunch';
    component.changed();
  }

  const SENT = {
    id: 't1', direction: 'SENT', fromUsername: 'alice', toUsername: 'bob', amount: 30_000, currency: 'VND',
    note: 'lunch', status: 'COMPLETED', createdAt: '2026-12-14T10:00:00Z', balanceAfter: 70_000,
  };

  it('sends the transfer with an Idempotency-Key', () => {
    fill();
    component.send();

    const req = http.expectOne('/api/transfers');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ toUsername: 'bob', amount: 30_000, currency: 'VND', note: 'lunch' });
    expect(req.request.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
    req.flush(SENT, { status: 201, statusText: 'Created' });

    expect(component.sent?.balanceAfter).toBe(70_000);
    expect(component.toUsername).toBe('');
  });

  it('retries a failed send with the same key, so the money cannot move twice', () => {
    fill();
    component.send();
    const first = http.expectOne('/api/transfers');
    const key = first.request.headers.get('Idempotency-Key');
    first.error(new ProgressEvent('error'), { status: 0, statusText: 'Unknown Error' });
    expect(component.error).toContain('Unable to reach the server');

    component.send();
    const retry = http.expectOne('/api/transfers');
    expect(retry.request.headers.get('Idempotency-Key')).toBe(key);
    retry.flush(SENT, { status: 201, statusText: 'Created' });
  });

  it('uses a new key when the form changes or after a successful send', () => {
    fill();
    component.send();
    const first = http.expectOne('/api/transfers');
    const key = first.request.headers.get('Idempotency-Key');
    first.flush({ code: 'insufficient_funds' }, { status: 422, statusText: 'Unprocessable Content' });
    expect(component.error).toBe('Your balance is too low for this transfer.');

    component.amount = 10_000;
    component.changed();
    component.send();
    const edited = http.expectOne('/api/transfers');
    expect(edited.request.headers.get('Idempotency-Key')).not.toBe(key);
    const editedKey = edited.request.headers.get('Idempotency-Key');
    edited.flush(SENT, { status: 201, statusText: 'Created' });

    fill();
    component.send();
    expect(http.expectOne('/api/transfers').request.headers.get('Idempotency-Key')).not.toBe(editedKey);
  });

  it('asks for a code for a large transfer, then sends it again with the same key', () => {
    fill();
    component.amount = 15_000_000;
    component.changed();
    component.send();
    const first = http.expectOne('/api/transfers');
    first.flush({ code: 'step_up_required' }, { status: 403, statusText: 'Forbidden' });
    expect(component.needsStepUp).toBe(true);

    component.code = '123456';
    component.confirmStepUp();
    http.expectOne('/api/users/me/step-up').flush({ accessToken: 'access-2', expiresIn: 900 });

    const retry = http.expectOne('/api/transfers');
    expect(retry.request.headers.get('Idempotency-Key')).toBe(first.request.headers.get('Idempotency-Key'));
    retry.flush({ ...SENT, amount: 15_000_000 }, { status: 201, statusText: 'Created' });
    expect(component.needsStepUp).toBe(false);
    expect(component.sent?.amount).toBe(15_000_000);
  });

  it('ignores a second click while a send is in flight', () => {
    fill();
    component.send();
    component.send();
    http.expectOne('/api/transfers');
    http.expectNone('/api/transfers');
  });
});
