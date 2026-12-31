import { buildTodoApp } from './app.js';
import { loadConfig } from './config.js';

async function main(): Promise<void> {
  const config = loadConfig();
  const app = buildTodoApp({ config });
  await new Promise<void>((resolve, reject) => {
    app.server.once('error', reject);
    app.server.listen(config.server.port, config.server.host, () => resolve());
  });
  process.stdout.write(
    `Todo API listening on http://${config.server.host}:${config.server.port}\n`,
  );

  let shuttingDown = false;
  const shutdown = (signal: string): void => {
    if (shuttingDown) return;
    shuttingDown = true;
    process.stdout.write(`Received ${signal}, shutting down\n`);
    const forceTimer = setTimeout(() => {
      process.exit(1);
    }, 5000);
    forceTimer.unref();
    void app.close().then(
      () => {
        clearTimeout(forceTimer);
        process.exit(0);
      },
      () => {
        clearTimeout(forceTimer);
        process.exit(1);
      },
    );
  };
  process.on('SIGINT', () => shutdown('SIGINT'));
  process.on('SIGTERM', () => shutdown('SIGTERM'));
}

main().catch((error: unknown) => {
  const message = error instanceof Error ? error.message : String(error);
  process.stderr.write(`Failed to start Todo API: ${message}\n`);
  process.exit(1);
});
