const { createProxyMiddleware } = require('http-proxy-middleware');

module.exports = function configureGateway(app) {
  const configured = process.env.CC_GATEWAY_ORIGIN;
  if (!configured) return;

  const gateway = new URL(configured);
  if (
    gateway.protocol !== 'https:' ||
    !['127.0.0.1', 'localhost', '[::1]'].includes(gateway.hostname) ||
    gateway.origin !== configured
  ) {
    throw new Error('CC_GATEWAY_ORIGIN must be a local HTTPS origin.');
  }

  app.use(
    createProxyMiddleware('/api/v1', {
      target: gateway.origin,
      changeOrigin: false,
      logLevel: 'error',
    }),
  );
};
