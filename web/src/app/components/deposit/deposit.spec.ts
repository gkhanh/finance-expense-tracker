import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { SocialAuthService } from '@abacritt/angularx-social-login';
import { DepositComponent } from './deposit';

describe('DepositComponent', () => {
  let fixture: ComponentFixture<DepositComponent>;
  let component: DepositComponent;
  let http: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [DepositComponent],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: SocialAuthService, useValue: { signOut: () => Promise.resolve() } },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(DepositComponent);
    component = fixture.componentInstance;
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
  });

  afterEach(() => component.ngOnDestroy());

  function load(sandboxEnabled: boolean): void {
    http.expectOne('/api/deposits/account').flush({ accountNumber: '970412345678', bankName: 'Demo Partner Bank' });
    http.expectOne('/api/accounts/me').flush({ id: 'a1', currency: 'VND', balance: 0, status: 'ACTIVE' });
    const sandbox = http.expectOne('/api/sandbox');
    if (sandboxEnabled) {
      sandbox.flush({ enabled: true, maxTopUp: 100_000_000, currency: 'VND' });
    } else {
      sandbox.flush({}, { status: 404, statusText: 'Not Found' });
    }
    fixture.detectChanges();
  }

  it('shows the customer account number', () => {
    load(false);

    expect(fixture.nativeElement.textContent).toContain('970412345678');
    expect(fixture.nativeElement.textContent).not.toContain('Send me a transfer');
  });

  it('asks the bank for a demo transfer and waits for the money', () => {
    vi.useFakeTimers();
    load(true);
    component.amount = 250_000;

    component.simulateTransfer();
    http.expectOne('/api/sandbox/bank-transfer').flush(
      { bankTransactionId: 't1', accountNumber: '970412345678', amount: 250_000 }, { status: 202, statusText: 'Accepted' });
    expect(component.notice).toContain('few seconds');

    vi.advanceTimersByTime(1000);
    http.expectOne('/api/accounts/me').flush({ id: 'a1', currency: 'VND', balance: 250_000, status: 'ACTIVE' });

    expect(component.balance).toBe(250_000);
    expect(component.notice).toBe('Money received.');
    vi.useRealTimers();
  });
});
