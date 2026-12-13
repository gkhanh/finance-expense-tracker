import {
  ApplicationConfig,
  importProvidersFrom,
  inject,
  provideAppInitializer,
  provideZoneChangeDetection,
} from '@angular/core';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { provideRouter } from '@angular/router';
import {
  GoogleLoginProvider,
  SOCIAL_AUTH_CONFIG,
  SocialAuthServiceConfig,
  SocialLoginModule,
} from '@abacritt/angularx-social-login';
import { routes } from './app.routes';
import { authInterceptor } from './interceptors/auth-interceptor';
import { AuthService } from './services/auth';
import { AuthConfigService } from './services/auth-config';

/** Google sign-in is offered only when identity-service has a client id configured. */
export function socialAuthConfig(config: AuthConfigService): Promise<SocialAuthServiceConfig> {
  return config.load().then((settings) => ({
    autoLogin: false,
    providers: settings.googleClientId
      ? [{ id: GoogleLoginProvider.PROVIDER_ID, provider: new GoogleLoginProvider(settings.googleClientId) }]
      : [],
    onError: (error: unknown) => console.error('Google sign-in error', error),
  }));
}

export const appConfig: ApplicationConfig = {
  providers: [
    provideZoneChangeDetection({ eventCoalescing: true }),
    provideRouter(routes),
    provideHttpClient(withInterceptors([authInterceptor])),
    importProvidersFrom(SocialLoginModule),
    { provide: SOCIAL_AUTH_CONFIG, useFactory: socialAuthConfig, deps: [AuthConfigService] },
    // Before the first route renders: turn the refresh cookie (if any) into a session.
    provideAppInitializer(() => inject(AuthService).restoreSession()),
  ],
};
