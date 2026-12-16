import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { SocialAuthService } from '@abacritt/angularx-social-login';
import { vi } from 'vitest';
import { today } from '../../../services/data';
import { ExpenseFormComponent } from './expense-form';

describe('ExpenseFormComponent', () => {
  let fixture: ComponentFixture<ExpenseFormComponent>;
  let http: HttpTestingController;
  let navigate: ReturnType<typeof vi.spyOn>;

  async function open(id?: string) {
    await TestBed.configureTestingModule({
      imports: [ExpenseFormComponent],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: SocialAuthService, useValue: { signOut: () => Promise.resolve() } },
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: convertToParamMap(id ? { id } : {}) } } },
      ],
    }).compileComponents();
    navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    fixture = TestBed.createComponent(ExpenseFormComponent);
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
  }

  it('adds one and keeps the key when the same one is sent again', async () => {
    await open();
    const form = fixture.componentInstance;
    Object.assign(form, { category: 'Food', description: ' Pho ', amount: 45_000 });
    form.save();
    form.save(); // a double click
    const first = http.expectOne({ method: 'POST', url: '/api/expenses' });
    expect(first.request.body).toEqual({ category: 'Food', description: 'Pho', amount: 45_000, date: today() });
    first.error(new ProgressEvent('offline'));
    expect(form.error).toContain('Unable to reach the server');

    form.save();
    const again = http.expectOne('/api/expenses');
    const key = first.request.headers.get('Idempotency-Key');
    expect(key).toMatch(/^[0-9a-f-]{36}$/);
    expect(again.request.headers.get('Idempotency-Key')).toBe(key);
    again.flush({});
    expect(navigate).toHaveBeenCalledWith(['/expenses']);
  });

  it('an edit after a failure makes it a new one', async () => {
    await open();
    const form = fixture.componentInstance;
    Object.assign(form, { category: 'Food', description: ' Pho ', amount: 45_000 });
    form.save();
    const first = http.expectOne('/api/expenses');
    first.flush({}, { status: 500, statusText: 'Error' });
    form.amount = 50_000;
    form.changed();
    form.save();
    expect(http.expectOne('/api/expenses').request.headers.get('Idempotency-Key'))
      .not.toBe(first.request.headers.get('Idempotency-Key'));
  });

  it('asks for every field', async () => {
    await open();
    fixture.componentInstance.save();
    http.expectNone('/api/expenses');
    expect(fixture.componentInstance.error).toBe('Please fill in every field.');
  });

  it('changes an existing one', async () => {
    await open('7');
    const form = fixture.componentInstance;
    http.expectOne('/api/expenses/7').flush({ id: '7', currency: 'VND', category: 'Food', description: 'Pho', amount: 1_000, date: '2026-12-01' });
    form.amount = 2_000;
    form.save();
    const put = http.expectOne({ method: 'PUT', url: '/api/expenses/7' });
    expect(put.request.body).toEqual({ category: 'Food', description: 'Pho', amount: 2_000, date: '2026-12-01' });
    put.flush({});
    expect(navigate).toHaveBeenCalledWith(['/expenses']);
  });

  it('never saves over one that could not be loaded', async () => {
    await open('7');
    http.expectOne('/api/expenses/7').flush({ detail: 'Expense not found.' }, { status: 404, statusText: 'Not Found' });
    Object.assign(fixture.componentInstance, { category: 'Food', description: ' Pho ', amount: 1 });
    fixture.componentInstance.save();
    http.expectNone((r) => r.method === 'PUT');
    expect(fixture.componentInstance.error).toBe('Expense not found.');
  });
});
