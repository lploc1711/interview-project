import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, forkJoin } from 'rxjs';
import { environment } from '../../../environments/environment';

export type ProductType = 'HEALTH' | 'AUTO' | 'TRAVEL';

export interface QuoteRequest {
  productType: ProductType;
  coverageAmount: number;
  applicantAge: number;
  promoCode?: string;
}

export interface QuoteResponse {
  quoteId: string;
  productType: ProductType;
  coverageAmount: number;
  monthlyPremium: number;
  totalPremium: number;
  promoApplied: boolean;
  validUntil: string;
}

export interface CheckoutRequest extends QuoteRequest {
  quoteId?: string;
}

export interface CheckoutResponse {
  policyId: string;
  userId: string;
  productType: ProductType;
  status: string;
  totalPremium: number;
  idempotencyKey: string;
  correlationId: string;
  createdAt: string;
}

export interface UserProfileApiResponse {
  userId: string;
  username: string;
  email: string;
  roles: string[];
}

@Injectable({ providedIn: 'root' })
export class CheckoutApiService {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = environment.apiBaseUrl;

  calculateQuote(payload: QuoteRequest): Observable<QuoteResponse> {
    return this.http.post<QuoteResponse>(`${this.baseUrl}/api/v1/quotes`, payload);
  }

  submitCheckout(payload: CheckoutRequest): Observable<CheckoutResponse> {
    return this.http.post<CheckoutResponse>(`${this.baseUrl}/api/v1/checkout`, payload);
  }

  getProfile(): Observable<UserProfileApiResponse> {
    return this.http.get<UserProfileApiResponse>(`${this.baseUrl}/api/v1/me`);
  }

  checkAdminHealth(): Observable<Record<string, unknown>> {
    return this.http.get<Record<string, unknown>>(`${this.baseUrl}/api/v1/admin/health`);
  }

  runParallelRefreshDrill(payload: QuoteRequest): Observable<[QuoteResponse, UserProfileApiResponse, QuoteResponse]> {
    return forkJoin([
      this.calculateQuote(payload),
      this.getProfile(),
      this.calculateQuote({ ...payload, productType: 'TRAVEL' })
    ]);
  }

  // Phase 2A (BEFORE FIX) Issue Lab endpoints
  runPromoRace(quota = 5, threads = 20): Observable<Record<string, unknown>> {
    return this.http.post<Record<string, unknown>>(
      `${this.baseUrl}/api/v1/lab/promo-race?code=DISCOVER20&quota=${quota}&threads=${threads}`,
      {}
    );
  }

  runPdfBurst(tasks = 10): Observable<Record<string, unknown>> {
    return this.http.post<Record<string, unknown>>(
      `${this.baseUrl}/api/v1/lab/pdf-burst?tasks=${tasks}`,
      {}
    );
  }

  explainPoliciesQuery(userId = 'user-042', status = 'ISSUED', days = 30): Observable<Record<string, unknown>> {
    return this.http.get<Record<string, unknown>>(
      `${this.baseUrl}/api/v1/lab/policies/explain?userId=${userId}&status=${status}&days=${days}`
    );
  }

  runCatalogStampede(threads = 15): Observable<Record<string, unknown>> {
    return this.http.post<Record<string, unknown>>(
      `${this.baseUrl}/api/v1/lab/catalog-stampede?threads=${threads}`,
      {}
    );
  }
}
