import { HttpClient, HttpHeaders, HttpParams } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { Observable, catchError, map, tap, throwError } from 'rxjs';
import { environment } from '../../../environments/environment';

export interface AuthUserProfile {
  sub: string;
  username: string;
  email: string;
  roles: string[];
}

interface TokenResponse {
  access_token: string;
  refresh_token: string;
  id_token?: string;
  expires_in: number;
}

const ACCESS_TOKEN_KEY = 'insurpay_access_token';
const REFRESH_TOKEN_KEY = 'insurpay_refresh_token';
const ID_TOKEN_KEY = 'insurpay_id_token';
const PKCE_VERIFIER_KEY = 'insurpay_pkce_verifier';

@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly http = inject(HttpClient);
  private readonly tokenEndpoint = `${environment.keycloak.issuer}/protocol/openid-connect/token`;
  private readonly authEndpoint = `${environment.keycloak.issuer}/protocol/openid-connect/auth`;
  private readonly logoutEndpoint = `${environment.keycloak.issuer}/protocol/openid-connect/logout`;

  readonly accessToken = signal<string | null>(sessionStorage.getItem(ACCESS_TOKEN_KEY));
  readonly authError = signal<string | null>(null);
  readonly isAuthenticated = computed(() => this.accessToken() !== null);
  readonly userProfile = computed<AuthUserProfile | null>(() => {
    const token = this.accessToken();
    return token ? this.decodeJwtProfile(token) : null;
  });

  async login(): Promise<void> {
    this.authError.set(null);
    const verifier = this.generateRandomString(64);
    const challenge = await this.sha256Base64Url(verifier);
    sessionStorage.setItem(PKCE_VERIFIER_KEY, verifier);

    const params = new URLSearchParams({
      client_id: environment.keycloak.clientId,
      redirect_uri: environment.keycloak.redirectUri,
      response_type: 'code',
      scope: 'openid profile email',
      code_challenge: challenge,
      code_challenge_method: 'S256'
    });

    window.location.href = `${this.authEndpoint}?${params.toString()}`;
  }

  handleCallback(code: string): Observable<void> {
    const verifier = sessionStorage.getItem(PKCE_VERIFIER_KEY);
    if (!verifier) {
      return throwError(() => new Error('Missing PKCE code_verifier in sessionStorage'));
    }

    const body = new HttpParams()
      .set('grant_type', 'authorization_code')
      .set('client_id', environment.keycloak.clientId)
      .set('code', code)
      .set('redirect_uri', environment.keycloak.redirectUri)
      .set('code_verifier', verifier);

    return this.http.post<TokenResponse>(this.tokenEndpoint, body.toString(), {
      headers: new HttpHeaders({ 'Content-Type': 'application/x-www-form-urlencoded' })
    }).pipe(
      tap((res) => {
        sessionStorage.removeItem(PKCE_VERIFIER_KEY);
        this.storeTokens(res);
      }),
      map(() => void 0),
      catchError((err) => {
        this.authError.set('Authorization code exchange failed');
        return throwError(() => err);
      })
    );
  }

  refreshToken(): Observable<string> {
    const refreshToken = sessionStorage.getItem(REFRESH_TOKEN_KEY);
    if (!refreshToken) {
      this.clearSession();
      return throwError(() => new Error('No refresh_token available'));
    }

    const body = new HttpParams()
      .set('grant_type', 'refresh_token')
      .set('client_id', environment.keycloak.clientId)
      .set('refresh_token', refreshToken);

    return this.http.post<TokenResponse>(this.tokenEndpoint, body.toString(), {
      headers: new HttpHeaders({ 'Content-Type': 'application/x-www-form-urlencoded' })
    }).pipe(
      tap((res) => this.storeTokens(res)),
      map((res) => res.access_token),
      catchError((err) => {
        this.clearSession();
        return throwError(() => err);
      })
    );
  }

  logout(): void {
    const idToken = sessionStorage.getItem(ID_TOKEN_KEY);
    this.clearSession();

    const params = new URLSearchParams({
      client_id: environment.keycloak.clientId,
      post_logout_redirect_uri: environment.keycloak.postLogoutRedirectUri
    });
    if (idToken) {
      params.set('id_token_hint', idToken);
    }
    window.location.href = `${this.logoutEndpoint}?${params.toString()}`;
  }

  clearSession(): void {
    sessionStorage.removeItem(ACCESS_TOKEN_KEY);
    sessionStorage.removeItem(REFRESH_TOKEN_KEY);
    sessionStorage.removeItem(ID_TOKEN_KEY);
    sessionStorage.removeItem(PKCE_VERIFIER_KEY);
    this.accessToken.set(null);
  }

  private storeTokens(res: TokenResponse): void {
    sessionStorage.setItem(ACCESS_TOKEN_KEY, res.access_token);
    if (res.refresh_token) {
      sessionStorage.setItem(REFRESH_TOKEN_KEY, res.refresh_token);
    }
    if (res.id_token) {
      sessionStorage.setItem(ID_TOKEN_KEY, res.id_token);
    }
    this.accessToken.set(res.access_token);
  }

  private decodeJwtProfile(token: string): AuthUserProfile | null {
    try {
      const payloadSegment = token.split('.')[1];
      const base64 = payloadSegment.replace(/-/g, '+').replace(/_/g, '/');
      const json = decodeURIComponent(
        atob(base64)
          .split('')
          .map((c) => '%' + ('00' + c.charCodeAt(0).toString(16)).slice(-2))
          .join('')
      );
      const claims = JSON.parse(json) as {
        sub?: string;
        preferred_username?: string;
        email?: string;
        realm_access?: { roles?: string[] };
      };
      return {
        sub: claims.sub ?? '',
        username: claims.preferred_username ?? 'unknown',
        email: claims.email ?? '',
        roles: claims.realm_access?.roles ?? []
      };
    } catch {
      return null;
    }
  }

  private generateRandomString(length: number): string {
    const charset = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~';
    const bytes = new Uint8Array(length);
    crypto.getRandomValues(bytes);
    return Array.from(bytes, (b) => charset[b % charset.length]).join('');
  }

  private async sha256Base64Url(input: string): Promise<string> {
    const encoded = new TextEncoder().encode(input);
    const digest = await crypto.subtle.digest('SHA-256', encoded);
    const bytes = new Uint8Array(digest);
    let binary = '';
    bytes.forEach((b) => (binary += String.fromCharCode(b)));
    return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  }
}
