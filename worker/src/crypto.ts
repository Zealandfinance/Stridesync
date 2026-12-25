const encoder = new TextEncoder();
const decoder = new TextDecoder();

export function toBase64Url(bytes: Uint8Array): string {
	let binary = "";
	for (let i = 0; i < bytes.length; i++) {
		binary += String.fromCharCode(bytes[i]);
	}
	return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

export function fromBase64Url(input: string): Uint8Array {
	const padded = input.replace(/-/g, "+").replace(/_/g, "/") + "===".slice((input.length + 3) % 4);
	const binary = atob(padded);
	const out = new Uint8Array(binary.length);
	for (let i = 0; i < binary.length; i++) {
		out[i] = binary.charCodeAt(i);
	}
	return out;
}

export function fromBase64Standard(input: string): Uint8Array {
	const binary = atob(input.trim());
	const out = new Uint8Array(binary.length);
	for (let i = 0; i < binary.length; i++) {
		out[i] = binary.charCodeAt(i);
	}
	return out;
}

export function toUint8Array(blob: unknown): Uint8Array {
	if (blob instanceof Uint8Array) return blob;
	if (blob instanceof ArrayBuffer) return new Uint8Array(blob);
	if (Array.isArray(blob)) return new Uint8Array(blob);
	throw new Error("Unsupported BLOB representation from D1");
}

export function randomTokenBase64Url(byteLength = 32): string {
	const bytes = new Uint8Array(byteLength);
	crypto.getRandomValues(bytes);
	return toBase64Url(bytes);
}

export async function sha256Bytes(data: Uint8Array | string): Promise<Uint8Array> {
	const raw = typeof data === "string" ? encoder.encode(data) : data;
	const copy = new Uint8Array(raw.byteLength);
	copy.set(raw);
	const digest = await crypto.subtle.digest("SHA-256", copy);
	return new Uint8Array(digest);
}

export async function sha256Hex(data: Uint8Array | string): Promise<string> {
	const bytes = await sha256Bytes(data);
	let hex = "";
	for (let i = 0; i < bytes.length; i++) {
		hex += bytes[i].toString(16).padStart(2, "0");
	}
	return hex;
}

export async function pkceChallengeS256(verifier: string): Promise<string> {
	const digest = await sha256Bytes(verifier);
	return toBase64Url(digest);
}

/**
 * Deterministic relay_events.event_id = sha256(feed:garmin_user_id:garmin_ref_id:key).
 */
export async function computeRelayEventId(
	feed: string,
	garminUserId: string,
	garminRefId: string,
	key: string,
): Promise<string> {
	return sha256Hex(`${feed}:${garminUserId}:${garminRefId}:${key}`);
}

export function constantTimeEqual(a: string, b: string): boolean {
	if (a.length !== b.length) return false;
	let diff = 0;
	for (let i = 0; i < a.length; i++) {
		diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
	}
	return diff === 0;
}

async function importHmacKey(secret: string): Promise<CryptoKey> {
	const rawKey = encoder.encode(secret);
	return crypto.subtle.importKey(
		"raw",
		rawKey,
		{ name: "HMAC", hash: "SHA-256" },
		false,
		["sign", "verify"],
	);
}

export async function hmacSignBase64Url(payload: string, secret: string): Promise<string> {
	const key = await importHmacKey(secret);
	const sig = await crypto.subtle.sign("HMAC", key, encoder.encode(payload));
	return toBase64Url(new Uint8Array(sig));
}

export async function hmacVerifyBase64Url(
	payload: string,
	signatureB64Url: string,
	secret: string,
): Promise<boolean> {
	const expected = await hmacSignBase64Url(payload, secret);
	return constantTimeEqual(expected, signatureB64Url);
}

async function importAesGcmKey(keyB64: string): Promise<CryptoKey> {
	const keyBytes = fromBase64Standard(keyB64);
	if (keyBytes.length !== 32) {
		throw new Error("TOKEN_ENCRYPTION_KEY_B64 must decode to 32 bytes (AES-256)");
	}
	const copy = new Uint8Array(32);
	copy.set(keyBytes);
	return crypto.subtle.importKey("raw", copy, { name: "AES-GCM" }, false, ["encrypt", "decrypt"]);
}

export async function aesGcmEncrypt(
	plaintext: string,
	keyB64: string,
	aad: string,
): Promise<{ ciphertext: Uint8Array; iv: Uint8Array }> {
	const key = await importAesGcmKey(keyB64);
	const iv = new Uint8Array(12);
	crypto.getRandomValues(iv);
	const aadBytes = encoder.encode(aad);
	const encrypted = await crypto.subtle.encrypt(
		{
			name: "AES-GCM",
			iv,
			additionalData: aadBytes,
			tagLength: 128,
		},
		key,
		encoder.encode(plaintext),
	);
	return { ciphertext: new Uint8Array(encrypted), iv };
}

export async function aesGcmDecrypt(
	ciphertext: Uint8Array,
	iv: Uint8Array,
	keyB64: string,
	aad: string,
): Promise<string> {
	const key = await importAesGcmKey(keyB64);
	const ivCopy = new Uint8Array(iv.byteLength);
	ivCopy.set(iv);
	const ctCopy = new Uint8Array(ciphertext.byteLength);
	ctCopy.set(ciphertext);
	const decrypted = await crypto.subtle.decrypt(
		{
			name: "AES-GCM",
			iv: ivCopy,
			additionalData: encoder.encode(aad),
			tagLength: 128,
		},
		key,
		ctCopy,
	);
	return decoder.decode(decrypted);
}
