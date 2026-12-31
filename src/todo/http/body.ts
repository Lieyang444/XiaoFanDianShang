import type { IncomingHttpHeaders, IncomingMessage } from 'node:http';

export const MAX_BODY_BYTES = 16384;

export function isSupportedContentType(header: string | undefined): boolean {
  if (typeof header !== 'string') return false;
  const parts = header.split(';');
  const mediaType = (parts[0] ?? '').trim().toLowerCase();
  if (mediaType !== 'application/json') return false;
  let seenCharset = false;
  for (const rawPart of parts.slice(1)) {
    const part = rawPart.trim();
    if (part.length === 0) return false;
    const eqIndex = part.indexOf('=');
    if (eqIndex === -1) return false;
    const name = part.slice(0, eqIndex).trim().toLowerCase();
    let value = part.slice(eqIndex + 1).trim();
    if (name !== 'charset') return false;
    if (seenCharset) return false;
    seenCharset = true;
    if (value.length >= 2 && value.startsWith('"') && value.endsWith('"')) {
      value = value.slice(1, -1);
    } else if (value.includes('"')) {
      return false;
    }
    if (value.toLowerCase() !== 'utf-8') return false;
  }
  return true;
}

export function isSupportedContentEncoding(header: string | undefined): boolean {
  if (header === undefined) return true;
  if (typeof header !== 'string') return false;
  return header.trim().toLowerCase() === 'identity';
}

export function validateBodyHeaders(headers: IncomingHttpHeaders): boolean {
  const contentType = headers['content-type'];
  const contentEncoding = headers['content-encoding'];
  return (
    isSupportedContentType(typeof contentType === 'string' ? contentType : undefined) &&
    isSupportedContentEncoding(typeof contentEncoding === 'string' ? contentEncoding : undefined)
  );
}

export function requestHasBody(req: IncomingMessage): boolean {
  const transferEncoding = req.headers['transfer-encoding'];
  if (typeof transferEncoding === 'string' && transferEncoding.length > 0) return true;
  const contentLength = req.headers['content-length'];
  if (typeof contentLength === 'string' && contentLength.length > 0) {
    const value = Number(contentLength);
    if (Number.isFinite(value) && value > 0) return true;
  }
  return false;
}

export type BodyReadResult =
  | { kind: 'complete'; buffer: Buffer }
  | { kind: 'too_large' }
  | { kind: 'aborted' };

export function readRequestBody(
  req: IncomingMessage,
  maxBytes: number = MAX_BODY_BYTES,
): Promise<BodyReadResult> {
  return new Promise((resolve) => {
    let settled = false;
    let total = 0;
    const chunks: Buffer[] = [];

    const finish = (result: BodyReadResult): void => {
      if (settled) return;
      settled = true;
      req.removeListener('data', onData);
      req.removeListener('end', onEnd);
      req.removeListener('error', onError);
      req.removeListener('aborted', onAborted);
      req.removeListener('close', onClose);
      if (result.kind !== 'complete') {
        req.pause();
      }
      resolve(result);
    };

    const onData = (chunk: Buffer): void => {
      total += chunk.length;
      if (total > maxBytes) {
        finish({ kind: 'too_large' });
        return;
      }
      chunks.push(chunk);
    };
    const onEnd = (): void => {
      finish({ kind: 'complete', buffer: Buffer.concat(chunks, total) });
    };
    const onError = (): void => {
      finish({ kind: 'aborted' });
    };
    const onAborted = (): void => {
      finish({ kind: 'aborted' });
    };
    const onClose = (): void => {
      if (!req.complete) {
        finish({ kind: 'aborted' });
      }
    };

    req.on('data', onData);
    req.on('end', onEnd);
    req.on('error', onError);
    req.on('aborted', onAborted);
    req.on('close', onClose);
  });
}
