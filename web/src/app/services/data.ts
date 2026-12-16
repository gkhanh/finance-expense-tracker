import { HttpClient, HttpHeaders, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { API_CONFIG } from '../config';

/** Something the user bought or paid. Amounts are whole đồng, dates are days: 2026-12-16. */
export interface Expense {
  id: string;
  amount: number;
  currency: string;
  category: string;
  description: string;
  date: string;
}
export type ExpenseInput = Pick<Expense, 'amount' | 'category' | 'description' | 'date'>;

/** Something the user earned, such as a salary. */
export interface Revenue {
  id: string;
  amount: number;
  currency: string;
  source: string;
  date: string;
}
export type RevenueInput = Pick<Revenue, 'amount' | 'source' | 'date'>;

export interface RecordPage<T> {
  items: T[];
  hasMore: boolean;
}

/** Months are 2026-12; trends are percent against the month before. */
export interface DashboardSummary {
  currency: string;
  netBalance: number;
  month: string;
  monthlyIncome: number;
  incomeTrend: number;
  monthlyExpense: number;
  expenseTrend: number;
}

export interface TrendPoint {
  month: string;
  income: number;
  incomeTrend: number;
  expense: number;
  expenseTrend: number;
}

export interface CategoryTotal {
  category: string;
  amount: number;
}

/** What the user writes down, and the reports about it. The wallet is in BankingService. */
@Injectable({ providedIn: 'root' })
export class DataService {
  private readonly http = inject(HttpClient);
  private readonly api = API_CONFIG.apiUrl;

  getExpenses(offset = 0): Observable<RecordPage<Expense>> {
    return this.http.get<RecordPage<Expense>>(`${this.api}/expenses`, { params: new HttpParams().set('offset', offset) });
  }

  getExpense(id: string): Observable<Expense> {
    return this.http.get<Expense>(`${this.api}/expenses/${id}`);
  }

  /** The caller keeps the key for a retry of the same expense, so it is added once. */
  createExpense(expense: ExpenseInput, idempotencyKey: string): Observable<Expense> {
    return this.http.post<Expense>(`${this.api}/expenses`, expense, { headers: this.idempotent(idempotencyKey) });
  }

  updateExpense(id: string, expense: ExpenseInput): Observable<Expense> {
    return this.http.put<Expense>(`${this.api}/expenses/${id}`, expense);
  }

  deleteExpense(id: string): Observable<void> {
    return this.http.delete<void>(`${this.api}/expenses/${id}`);
  }

  getRevenues(offset = 0): Observable<RecordPage<Revenue>> {
    return this.http.get<RecordPage<Revenue>>(`${this.api}/revenues`, { params: new HttpParams().set('offset', offset) });
  }

  getRevenue(id: string): Observable<Revenue> {
    return this.http.get<Revenue>(`${this.api}/revenues/${id}`);
  }

  createRevenue(revenue: RevenueInput, idempotencyKey: string): Observable<Revenue> {
    return this.http.post<Revenue>(`${this.api}/revenues`, revenue, { headers: this.idempotent(idempotencyKey) });
  }

  updateRevenue(id: string, revenue: RevenueInput): Observable<Revenue> {
    return this.http.put<Revenue>(`${this.api}/revenues/${id}`, revenue);
  }

  deleteRevenue(id: string): Observable<void> {
    return this.http.delete<void>(`${this.api}/revenues/${id}`);
  }

  getDashboardSummary(): Observable<DashboardSummary> {
    return this.http.get<DashboardSummary>(`${this.api}/reports/summary`);
  }

  getTrend(): Observable<TrendPoint[]> {
    return this.http.get<TrendPoint[]>(`${this.api}/reports/trend`);
  }

  getCategoryBreakdown(): Observable<CategoryTotal[]> {
    return this.http.get<CategoryTotal[]>(`${this.api}/reports/breakdown`);
  }

  private idempotent(key: string): HttpHeaders {
    return new HttpHeaders({ 'Idempotency-Key': key });
  }
}

/** Today where the user is. toISOString() would give yesterday in Vietnam until 7 in the morning. */
export function today(now = new Date()): string {
  const two = (n: number) => String(n).padStart(2, '0');
  return `${now.getFullYear()}-${two(now.getMonth() + 1)}-${two(now.getDate())}`;
}
