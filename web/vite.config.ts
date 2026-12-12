import { defineConfig, type Plugin } from 'vite';
import extractHandler from './api/extract';
import streamHandler from './api/stream';

function localEdgeApiPlugin(): Plugin {
  return {
    name: 'clipbeam-local-edge-api',
    configureServer(server) {
      server.middlewares.use(async (req, res, next) => {
        if (!req.url || (!req.url.startsWith('/api/extract') && !req.url.startsWith('/api/stream'))) {
          return next();
        }
        try {
          const fullUrl = `http://${req.headers.host || 'localhost:5173'}${req.url}`;
          let body: Buffer | undefined;
          if (req.method === 'POST') {
            const chunks: Buffer[] = [];
            for await (const c of req) chunks.push(Buffer.isBuffer(c) ? c : Buffer.from(c));
            body = Buffer.concat(chunks);
          }
          const headers = new Headers();
          for (const [k, v] of Object.entries(req.headers)) {
            if (typeof v === 'string') headers.set(k, v);
          }
          const webReq = new Request(fullUrl, {
            method: req.method,
            headers,
            body: body ? new Uint8Array(body) : undefined,
          });
          const webRes = req.url.startsWith('/api/extract')
            ? await extractHandler(webReq)
            : await streamHandler(webReq);

          res.statusCode = webRes.status;
          webRes.headers.forEach((value, key) => {
            if (key.toLowerCase() !== 'transfer-encoding') res.setHeader(key, value);
          });
          if (!webRes.body) {
            res.end();
            return;
          }
          const reader = webRes.body.getReader();
          while (true) {
            const { value, done } = await reader.read();
            if (done) break;
            res.write(Buffer.from(value));
          }
          res.end();
        } catch (err) {
          res.statusCode = 500;
          res.end(String(err));
        }
      });
    },
  };
}

export default defineConfig({
  plugins: [localEdgeApiPlugin()],
  build: {
    target: 'es2022',
  },
});
