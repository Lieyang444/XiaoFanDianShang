import type { IncomingMessage, ServerResponse } from 'node:http';
import type { Socket } from 'node:net';
import { toErrorResponse, type AppError } from '../errors.js';

export function sendJson(
  res: ServerResponse,
  status: number,
  body: unknown,
  headers: Record<string, string> = {},
): void {
  const payload = Buffer.from(JSON.stringify(body), 'utf8');
  res.statusCode = status;
  res.setHeader('Cache-Control', 'no-store');
  res.setHeader('Content-Type', 'application/json; charset=utf-8');
  res.setHeader('Content-Length', String(payload.length));
  for (const [name, value] of Object.entries(headers)) {
    res.setHeader(name, value);
  }
  res.end(payload);
}

export function sendNoContent(
  res: ServerResponse,
  headers: Record<string, string> = {},
): void {
  res.statusCode = 204;
  res.setHeader('Cache-Control', 'no-store');
  for (const [name, value] of Object.entries(headers)) {
    res.setHeader(name, value);
  }
  res.end();
}

export function sendError(res: ServerResponse, error: AppError): void {
  const headers: Record<string, string> = {};
  if (error.retryAfterSeconds !== undefined) {
    headers['Retry-After'] = String(error.retryAfterSeconds);
  }
  if (error.allow !== undefined) {
    headers.Allow = error.allow;
  }
  sendJson(res, error.status, toErrorResponse(error), headers);
}

const STATUS_TEXT: Record<number, string> = {
  200: 'OK',
  201: 'Created',
  204: 'No Content',
  400: 'Bad Request',
  401: 'Unauthorized',
  404: 'Not Found',
  405: 'Method Not Allowed',
  409: 'Conflict',
  413: 'Payload Too Large',
  414: 'URI Too Long',
  415: 'Unsupported Media Type',
  429: 'Too Many Requests',
  500: 'Internal Server Error',
};

/**
 * 在请求体尚未完整读取时，Node 的 ServerResponse 在 finish 后会立即销毁套接字，
 * 导致仍在发送请求体的客户端收不到响应。这里直接向套接字写入完整响应后优雅半关闭，
 * 既停止读取请求体，也保证客户端可靠收到响应。
 */
export function sendRawAndClose(
  req: IncomingMessage,
  res: ServerResponse,
  status: number,
  payload: Buffer | null,
  headers: Record<string, string> = {},
  suppressBody = false,
): void {
  const socket = req.socket as Socket;
  if (socket.destroyed) return;
  socket.on('error', () => {
    // 客户端可能已中断连接。
  });
  req.on('error', () => {
    // 客户端可能已中断连接。
  });
  try {
    const detach = (res as unknown as { detachSocket?: (target: Socket) => void }).detachSocket;
    if (typeof detach === 'function') detach.call(res, socket);
  } catch {
    // 若无法分离，仍继续直接写入套接字。
  }
  const lines = [`HTTP/1.1 ${status} ${STATUS_TEXT[status] ?? 'Error'}`];
  const merged: Record<string, string> = {
    'Cache-Control': 'no-store',
    Connection: 'close',
    ...headers,
  };
  if (payload !== null) {
    merged['Content-Type'] ??= 'application/json; charset=utf-8';
    merged['Content-Length'] = String(payload.length);
  }
  for (const [name, value] of Object.entries(merged)) {
    lines.push(`${name}: ${value}`);
  }
  const headerBuffer = Buffer.from(`${lines.join('\r\n')}\r\n\r\n`, 'latin1');
  const bodyBuffer = payload !== null && !suppressBody ? payload : Buffer.alloc(0);
  socket.write(Buffer.concat([headerBuffer, bodyBuffer]), () => {
    if (!socket.destroyed) socket.end();
  });
}

export function sendRawJsonAndClose(
  req: IncomingMessage,
  res: ServerResponse,
  status: number,
  body: unknown,
  headers: Record<string, string> = {},
  suppressBody = false,
): void {
  const payload = Buffer.from(JSON.stringify(body), 'utf8');
  sendRawAndClose(req, res, status, payload, headers, suppressBody);
}

export function sendRawNoContentAndClose(
  req: IncomingMessage,
  res: ServerResponse,
  headers: Record<string, string> = {},
): void {
  sendRawAndClose(req, res, 204, null, headers, true);
}

export function sendRawErrorAndClose(
  req: IncomingMessage,
  res: ServerResponse,
  error: AppError,
  suppressBody = false,
): void {
  const headers: Record<string, string> = {};
  if (error.retryAfterSeconds !== undefined) {
    headers['Retry-After'] = String(error.retryAfterSeconds);
  }
  if (error.allow !== undefined) {
    headers.Allow = error.allow;
  }
  sendRawJsonAndClose(req, res, error.status, toErrorResponse(error), headers, suppressBody);
}
