import axios, { AxiosInstance } from 'axios';

export type PortalScope = 'admin' | 'owner';

export const tokenStore = {
  get(scope: PortalScope, key: 'access' | 'refresh' | 'branch') {
    return sessionStorage.getItem(`${scope}_${key}`);
  },
  set(scope: PortalScope, key: 'access' | 'refresh' | 'branch', val: string) {
    sessionStorage.setItem(`${scope}_${key}`, val);
  },
  clear(scope: PortalScope) {
    ['access', 'refresh', 'branch'].forEach((k) => sessionStorage.removeItem(`${scope}_${k}`));
  },
};

export function createScopedClient(scope: PortalScope, onUnauthorized?: () => void): AxiosInstance {
  const client = axios.create({
    baseURL: '/api/v1',
    headers: { 'Content-Type': 'application/json' },
  });

  client.interceptors.request.use((config) => {
    const token = tokenStore.get(scope, 'access');
    if (token) {
      config.headers.Authorization = `Bearer ${token}`;
    }
    return config;
  });

  client.interceptors.response.use(
    (res) => res.data?.data ?? res.data,
    async (error) => {
      const original = error.config;
      if (
        error.response?.status === 401 &&
        !original._retry &&
        !original.url?.startsWith('/public/')
      ) {
        const refresh = tokenStore.get(scope, 'refresh');
        if (refresh) {
          original._retry = true;
          try {
            const resp = await axios.post('/api/v1/public/auth/refresh', {
              refreshToken: refresh,
            });
            const tokens = resp.data?.data;
            if (tokens?.accessToken) {
              tokenStore.set(scope, 'access', tokens.accessToken);
              tokenStore.set(scope, 'refresh', tokens.refreshToken);
              original.headers.Authorization = `Bearer ${tokens.accessToken}`;
              return client(original);
            }
          } catch {
            // refresh failed
          }
        }
        tokenStore.clear(scope);
        onUnauthorized?.();
      }
      const errObj = error.response?.data?.error;
      const msg = errObj
        ? `${errObj.code}: ${errObj.message}`
        : error.message || `HTTP ${error.response?.status || 500}`;
      return Promise.reject(new Error(msg));
    }
  );

  return client;
}
