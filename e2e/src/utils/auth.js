const axios = require('axios');

const KEYCLOAK_URL = process.env.KEYCLOAK_URL || 'http://localhost:8080';
const REALM = process.env.KEYCLOAK_REALM || 'insurpay';
const E2E_CLIENT_ID = process.env.E2E_CLIENT_ID || 'insurpay-e2e';
const USERNAME = process.env.E2E_USERNAME || 'customer1';
const PASSWORD = process.env.E2E_PASSWORD || 'customer1';
const KC_ADMIN_USER = process.env.KC_ADMIN_USER || 'admin';
const KC_ADMIN_PASS = process.env.KC_ADMIN_PASS || 'admin';

async function requestUserToken(username = USERNAME, password = PASSWORD) {
  const tokenUrl = `${KEYCLOAK_URL}/realms/${REALM}/protocol/openid-connect/token`;
  const params = new URLSearchParams({
    grant_type: 'password',
    client_id: E2E_CLIENT_ID,
    username,
    password
  });

  const { data } = await axios.post(tokenUrl, params.toString(), {
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' }
  });
  return data.access_token;
}

/**
 * If Keycloak was started before insurpay-e2e was added to insurpay-realm.json,
 * automatically register the direct-grant client via Keycloak Admin REST API.
 */
async function ensureE2eClientExists() {
  const adminTokenUrl = `${KEYCLOAK_URL}/realms/master/protocol/openid-connect/token`;
  const adminParams = new URLSearchParams({
    grant_type: 'password',
    client_id: 'admin-cli',
    username: KC_ADMIN_USER,
    password: KC_ADMIN_PASS
  });

  const { data: adminToken } = await axios.post(adminTokenUrl, adminParams.toString(), {
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' }
  });

  const adminHeaders = { Authorization: `Bearer ${adminToken.access_token}` };
  const clientsUrl = `${KEYCLOAK_URL}/admin/realms/${REALM}/clients`;

  const { data: existing } = await axios.get(`${clientsUrl}?clientId=${E2E_CLIENT_ID}`, {
    headers: adminHeaders
  });

  if (existing.length > 0) {
    return;
  }

  console.log(`[auth] Registering Keycloak client '${E2E_CLIENT_ID}' for E2E scripts...`);
  await axios.post(
    clientsUrl,
    {
      clientId: E2E_CLIENT_ID,
      name: 'InsurPay E2E Test Scripts',
      enabled: true,
      publicClient: true,
      standardFlowEnabled: false,
      directAccessGrantsEnabled: true,
      protocol: 'openid-connect',
      protocolMappers: [
        {
          name: 'realm-roles',
          protocol: 'openid-connect',
          protocolMapper: 'oidc-usermodel-realm-role-mapper',
          consentRequired: false,
          config: {
            multivalued: 'true',
            'userinfo.token.claim': 'true',
            'id.token.claim': 'true',
            'access.token.claim': 'true',
            'claim.name': 'realm_access.roles',
            'jsonType.label': 'String'
          }
        }
      ]
    },
    { headers: adminHeaders }
  );
}

async function getAccessTokenFor(username, password) {
  try {
    return await requestUserToken(username, password);
  } catch (err) {
    const status = err.response?.status;
    const errorCode = err.response?.data?.error;
    if (status === 400 || status === 401 || errorCode === 'invalid_client' || errorCode === 'unauthorized_client') {
      await ensureE2eClientExists();
      return await requestUserToken(username, password);
    }
    throw err;
  }
}

async function getAccessToken() {
  if (process.env.ACCESS_TOKEN) {
    return process.env.ACCESS_TOKEN;
  }
  return getAccessTokenFor(USERNAME, PASSWORD);
}

async function getAdminAccessToken() {
  return getAccessTokenFor(process.env.E2E_ADMIN_USERNAME || 'admin1', process.env.E2E_ADMIN_PASSWORD || 'admin1');
}

module.exports = { getAccessToken, getAdminAccessToken };
