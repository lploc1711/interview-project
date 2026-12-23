export const environment = {
  apiBaseUrl: 'http://localhost:8081',
  keycloak: {
    issuer: 'http://localhost:8080/realms/insurpay',
    clientId: 'insurpay-web',
    redirectUri: 'http://localhost:4200/callback',
    postLogoutRedirectUri: 'http://localhost:4200/'
  }
};
