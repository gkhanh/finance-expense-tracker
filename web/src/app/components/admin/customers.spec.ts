import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { SocialAuthService } from '@abacritt/angularx-social-login';
import { AuthService } from '../../services/auth';
import { SESSION } from '../../testing/fixtures';
import { CustomersComponent } from './customers';

const CUSTOMER = { id: 'c1', username: 'bob', status: 'ACTIVE', balance: 250000, currency: 'VND' };

describe('CustomersComponent', () => {
  let fixture: ComponentFixture<CustomersComponent>;
  let http: HttpTestingController;
  const page = () => fixture.nativeElement as HTMLElement;

  async function open(role: string) {
    await TestBed.configureTestingModule({
      imports: [CustomersComponent],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: SocialAuthService, useValue: { signOut: () => Promise.resolve() } },
      ],
    }).compileComponents();
    TestBed.inject(AuthService).user.set({ ...SESSION.user, role });
    fixture = TestBed.createComponent(CustomersComponent);
    http = TestBed.inject(HttpTestingController);
    fixture.componentInstance.username = 'bob';
    fixture.componentInstance.find();
    http.expectOne('/api/admin/customers?username=bob').flush(CUSTOMER);
    fixture.detectChanges();
    await fixture.whenStable();
  }

  it('lets an admin freeze a customer with a reason', async () => {
    await open('ADMIN');
    expect(page().querySelector('.customer')!.textContent).toContain('@bob');

    fixture.componentInstance.reason = 'Stolen phone';
    fixture.componentInstance.setStatus('FROZEN');
    const request = http.expectOne('/api/admin/customers/c1/status');
    expect(request.request.body).toEqual({ status: 'FROZEN', reason: 'Stolen phone' });
    request.flush({ ...CUSTOMER, status: 'FROZEN' });
    fixture.detectChanges();

    expect(page().querySelector('.customer')!.textContent).toContain('Unfreeze');
  });

  it('only shows the customer to finance staff', async () => {
    await open('FINANCE');

    expect(page().querySelector('.customer')!.textContent).toContain('ACTIVE');
    expect(page().querySelector('.customer button')).toBeNull();
  });
});
