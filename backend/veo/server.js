import { createPublicKey, verify } from "node:crypto";
import { createServer } from "node:http";
import { Readable } from "node:stream";

const port = Number(process.env.PORT || 8080);
const apiKey = process.env.GEMINI_API_KEY;
const projectNumber = process.env.FIREBASE_PROJECT_NUMBER;
const appId = process.env.FIREBASE_APP_ID;
const apiBase = "https://generativelanguage.googleapis.com/v1beta";
const jwksUrl = "https://firebaseappcheck.googleapis.com/v1/jwks";
const maxRequestBytes = 16 * 1024;
let cachedKeys;
let keysExpireAt = 0;

function sendJson(response, status, body) {
  response.writeHead(status, {
    "content-type": "application/json; charset=utf-8",
    "cache-control": "no-store",
  });
  response.end(JSON.stringify(body));
}

async function readJson(request) {
  let size = 0;
  const chunks = [];
  for await (const chunk of request) {
    size += chunk.length;
    if (size > maxRequestBytes) throw Object.assign(new Error("Request is too large."), { status: 413 });
    chunks.push(chunk);
  }
  try {
    return JSON.parse(Buffer.concat(chunks).toString("utf8"));
  } catch {
    throw Object.assign(new Error("Request body must be valid JSON."), { status: 400 });
  }
}

async function appCheckKeys() {
  if (cachedKeys && Date.now() < keysExpireAt) return cachedKeys;
  const response = await fetch(jwksUrl, { signal: AbortSignal.timeout(10_000) });
  if (!response.ok) throw new Error("App Check key service is unavailable.");
  const jwks = await response.json();
  cachedKeys = new Map(jwks.keys.map((key) => [key.kid, key]));
  keysExpireAt = Date.now() + 60 * 60 * 1000;
  return cachedKeys;
}

async function verifyAppCheck(request) {
  if (!projectNumber || !appId) throw new Error("App Check is not configured.");
  const token = request.headers["x-firebase-appcheck"];
  if (typeof token !== "string") throw Object.assign(new Error("App verification required."), { status: 401 });
  const parts = token.split(".");
  if (parts.length !== 3) throw Object.assign(new Error("Invalid app verification token."), { status: 401 });
  let header;
  let claims;
  try {
    header = JSON.parse(Buffer.from(parts[0], "base64url").toString("utf8"));
    claims = JSON.parse(Buffer.from(parts[1], "base64url").toString("utf8"));
  } catch {
    throw Object.assign(new Error("Invalid app verification token."), { status: 401 });
  }
  if (!header || typeof header !== "object" || !claims || typeof claims !== "object") {
    throw Object.assign(new Error("Invalid app verification token."), { status: 401 });
  }
  if (header.alg !== "RS256" || typeof header.kid !== "string") {
    throw Object.assign(new Error("Invalid app verification token."), { status: 401 });
  }
  const key = (await appCheckKeys()).get(header.kid);
  const signatureValid = key && verify(
    "RSA-SHA256",
    Buffer.from(`${parts[0]}.${parts[1]}`),
    createPublicKey({ key, format: "jwk" }),
    Buffer.from(parts[2], "base64url"),
  );
  const audience = Array.isArray(claims.aud) ? claims.aud : [claims.aud];
  const nowSeconds = Math.floor(Date.now() / 1000);
  if (
    !signatureValid ||
    claims.iss !== `https://firebaseappcheck.googleapis.com/${projectNumber}` ||
    !audience.includes(`projects/${projectNumber}`) ||
    claims.sub !== appId ||
    !Number.isFinite(claims.exp) ||
    claims.exp <= nowSeconds ||
    !Number.isFinite(claims.iat) ||
    claims.iat > nowSeconds + 60
  ) {
    throw Object.assign(new Error("App verification failed."), { status: 401 });
  }
}

function validateOperationName(name) {
  if (
    typeof name !== "string" ||
    !/^(?:models\/veo-3\.1-generate-preview\/)?operations\/[A-Za-z0-9_-]+$/.test(name)
  ) {
    throw Object.assign(new Error("Invalid generation operation."), { status: 400 });
  }
  return name;
}

async function geminiJson(url, body) {
  const response = await fetch(url, {
    method: body ? "POST" : "GET",
    headers: {
      "x-goog-api-key": apiKey,
      ...(body ? { "content-type": "application/json" } : {}),
    },
    body: body ? JSON.stringify(body) : undefined,
    signal: AbortSignal.timeout(60_000),
  });
  const text = await response.text();
  let data;
  try {
    data = JSON.parse(text);
  } catch {
    data = {};
  }
  if (!response.ok) {
    const message = data.error?.message || "The video provider rejected the request.";
    throw Object.assign(new Error(message), { status: response.status >= 500 ? 502 : response.status });
  }
  return data;
}

async function route(request, response) {
  const url = new URL(request.url, `http://${request.headers.host || "localhost"}`);
  if (request.method === "GET" && url.pathname === "/healthz") {
    return sendJson(response, 200, { status: "ok" });
  }
  await verifyAppCheck(request);

  if (request.method === "POST" && url.pathname === "/v1/videos") {
    const body = await readJson(request);
    const prompt = typeof body.prompt === "string" ? body.prompt.trim() : "";
    const aspectRatio = body.aspectRatio;
    const resolution = body.resolution;
    if (!prompt || prompt.length > 2_000) {
      throw Object.assign(new Error("Prompt must contain between 1 and 2000 characters."), { status: 400 });
    }
    if (!["16:9", "9:16"].includes(aspectRatio) || !["720p", "1080p"].includes(resolution)) {
      throw Object.assign(new Error("Unsupported aspect ratio or resolution."), { status: 400 });
    }
    const operation = await geminiJson(
      `${apiBase}/models/veo-3.1-generate-preview:predictLongRunning`,
      {
        instances: [{ prompt }],
        parameters: { aspectRatio, resolution },
      },
    );
    if (typeof operation.name !== "string") {
      throw Object.assign(new Error("The provider did not return an operation name."), { status: 502 });
    }
    return sendJson(response, 202, { name: validateOperationName(operation.name) });
  }

  if (request.method === "GET" && url.pathname === "/v1/videos/status") {
    const name = validateOperationName(url.searchParams.get("name"));
    const operation = await geminiJson(`${apiBase}/${name}`);
    if (operation.error) {
      return sendJson(response, 200, {
        done: true,
        error: operation.error.message || "Video generation failed.",
      });
    }
    return sendJson(response, 200, { done: Boolean(operation.done) });
  }

  if (request.method === "GET" && url.pathname === "/v1/videos/download") {
    const name = validateOperationName(url.searchParams.get("name"));
    const operation = await geminiJson(`${apiBase}/${name}`);
    const videoUri = operation.response?.generateVideoResponse?.generatedSamples?.[0]?.video?.uri;
    if (!operation.done || typeof videoUri !== "string") {
      throw Object.assign(new Error("Generated video is not ready."), { status: 409 });
    }
    const videoResponse = await fetch(videoUri, {
      headers: { "x-goog-api-key": apiKey },
      signal: AbortSignal.timeout(10 * 60 * 1000),
    });
    if (!videoResponse.ok || !videoResponse.body) {
      throw Object.assign(new Error("Unable to download the generated video."), { status: 502 });
    }
    response.writeHead(200, {
      "content-type": "video/mp4",
      "content-disposition": 'attachment; filename="pixo-veo.mp4"',
      "cache-control": "no-store",
    });
    Readable.fromWeb(videoResponse.body).pipe(response);
    return;
  }

  return sendJson(response, 404, { error: "Not found." });
}

if (!apiKey) throw new Error("GEMINI_API_KEY must be provided by Secret Manager.");

createServer((request, response) => {
  route(request, response).catch((error) => {
    if (response.headersSent) {
      response.destroy(error);
      return;
    }
    const status = Number.isInteger(error.status) ? error.status : 500;
    if (status >= 500) console.error(error.message);
    sendJson(response, status, { error: error.message || "Unexpected server error." });
  });
}).listen(port, "0.0.0.0", () => {
  console.log(`Pixo Veo backend listening on ${port}`);
});
