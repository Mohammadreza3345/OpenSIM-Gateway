<?php
/**
 * OpenSIM Gateway — PHP client (>= 7.4, ext-curl).
 *
 *   $gw = new OpenSimGateway('http://127.0.0.1:8443', ['apiKey' => 'osg_ab12_...']);
 *   $gw->sendSms('+15550001111', 'hello');
 *
 * Webhook receivers: OpenSimGateway::verifyWebhook($secret, getallheaders(), $rawBody)
 */

declare(strict_types=1);

class OpenSimGatewayException extends RuntimeException
{
    /** @var int */
    public $status;
    /** @var string */
    public $errorCode;
    /** @var string|null */
    public $field;

    public function __construct(int $status, string $code, string $message, ?string $field = null)
    {
        $this->status = $status;
        $this->errorCode = $code;
        $this->field = $field;
        parent::__construct($status . ' ' . $code . ': ' . $message);
    }
}

class OpenSimGateway
{
    private const REPLAY_WINDOW_SECONDS = 300;

    private string $baseUrl;
    private ?string $apiKey;
    private int $timeout;
    private ?string $cookie = null;
    private ?string $csrf = null;

    public function __construct(string $baseUrl, array $options = [])
    {
        $this->baseUrl = rtrim($baseUrl, '/') . '/api/v1';
        $this->apiKey = $options['apiKey'] ?? null;
        $this->timeout = (int) ($options['timeoutSeconds'] ?? 15);
    }

    // ------------------------------------------------------------ transport

    private function request(
        string $method,
        string $path,
        ?array $body = null,
        array $query = [],
        bool $raw = false,
        array $extraHeaders = []
    ) {
        $url = $this->baseUrl . $path;
        if ($query !== []) {
            $url .= '?' . http_build_query(array_filter($query, static fn ($v) => $v !== null));
        }
        $headers = array_merge(['Accept: application/json'], $extraHeaders);
        if ($body !== null) {
            $headers[] = 'Content-Type: application/json; charset=utf-8';
        }
        if ($this->apiKey !== null) {
            $headers[] = 'Authorization: Bearer ' . $this->apiKey;
        }
        if ($this->cookie !== null) {
            $headers[] = 'Cookie: ' . $this->cookie;
            if ($this->csrf !== null && in_array($method, ['POST', 'PATCH', 'PUT', 'DELETE'], true)) {
                $headers[] = 'X-OSG-CSRF: ' . $this->csrf;
            }
        }

        $handle = curl_init($url);
        curl_setopt_array($handle, [
            CURLOPT_CUSTOMREQUEST => $method,
            CURLOPT_RETURNTRANSFER => true,
            CURLOPT_HEADER => false,
            CURLOPT_TIMEOUT => $this->timeout,
            CURLOPT_HTTPHEADER => $headers,
            CURLOPT_FOLLOWLOCATION => false,
        ]);
        if ($body !== null) {
            curl_setopt($handle, CURLOPT_POSTFIELDS, json_encode($body));
        }
        $responseBody = curl_exec($handle);
        if ($responseBody === false) {
            $message = curl_error($handle);
            curl_close($handle);
            throw new OpenSimGatewayException(0, 'transport_error', $message);
        }
        $status = (int) curl_getinfo($handle, CURLINFO_RESPONSE_CODE);
        curl_close($handle);

        if ($status >= 400) {
            $decoded = json_decode($responseBody, true);
            $error = is_array($decoded) ? ($decoded['error'] ?? $decoded) : [];
            throw new OpenSimGatewayException(
                $status,
                (string) ($error['code'] ?? 'http_error'),
                (string) ($error['message'] ?? 'request failed'),
                isset($error['field']) ? (string) $error['field'] : null
            );
        }
        return $raw ? $responseBody : json_decode($responseBody, true);
    }

    // ----------------------------------------------------------------- auth

    /** Password login for the web-panel protocol (cookie + CSRF token). */
    public function login(string $password): array
    {
        $handle = curl_init($this->baseUrl . '/auth/login');
        curl_setopt_array($handle, [
            CURLOPT_POST => true,
            CURLOPT_POSTFIELDS => json_encode(['password' => $password]),
            CURLOPT_RETURNTRANSFER => true,
            CURLOPT_HEADER => true,
            CURLOPT_TIMEOUT => $this->timeout,
            CURLOPT_HTTPHEADER => ['Content-Type: application/json'],
        ]);
        $response = curl_exec($handle);
        $status = (int) curl_getinfo($handle, CURLINFO_RESPONSE_CODE);
        $headerSize = (int) curl_getinfo($handle, CURLINFO_HEADER_SIZE);
        curl_close($handle);
        if ($response === false || $status >= 400) {
            throw new OpenSimGatewayException($status, 'login_failed', 'The password was rejected.');
        }
        $headers = substr($response, 0, $headerSize);
        $body = json_decode(substr($response, $headerSize), true);
        if (preg_match('/^Set-Cookie:\s*([^;\r\n]+)/mi', $headers, $match) === 1) {
            $this->cookie = $match[1];
        }
        $this->csrf = $body['data']['csrf_token'] ?? null;
        return $body;
    }

    public function logout(): array
    {
        $result = $this->request('POST', '/auth/logout');
        $this->cookie = null;
        $this->csrf = null;
        return $result;
    }

    // --------------------------------------------------------------- device

    public function health(): array
    {
        return $this->request('GET', '/health');
    }

    public function status(): array
    {
        return $this->request('GET', '/device/status');
    }

    /** What the phone can actually do. Check before assuming a feature exists. */
    public function capabilities(): array
    {
        return $this->request('GET', '/device/capabilities');
    }

    public function diagnostics(): array
    {
        return $this->request('GET', '/device/diagnostics');
    }

    public function sims(): array
    {
        return $this->request('GET', '/device/sims');
    }

    // -------------------------------------------------------------- message

    public function sendSms(
        string $to,
        string $message,
        ?int $subscriptionId = null,
        ?string $idempotencyKey = null,
        ?string $templateId = null,
        array $variables = []
    ): array {
        $body = ['to' => $to, 'message' => $message];
        if ($subscriptionId !== null) {
            $body['sim'] = ['subscription_id' => $subscriptionId];
        }
        if ($templateId !== null) {
            $body['template_id'] = $templateId;
            $body['variables'] = $variables;
        }
        // Idempotency is a header: the gateway reads `Idempotency-Key`.
        $headers = $idempotencyKey === null ? [] : ['Idempotency-Key: ' . $idempotencyKey];
        return $this->request('POST', '/sms/send', $body, [], false, $headers);
    }

    public function sendBulk(array $messages): array
    {
        return $this->request('POST', '/sms/bulk', ['messages' => $messages]);
    }

    /** $scheduledAt is epoch **milliseconds** and must be in the future. */
    public function scheduleSms(string $to, string $message, int $scheduledAt, ?int $subscriptionId = null): array
    {
        $body = ['to' => $to, 'message' => $message, 'scheduled_at' => $scheduledAt];
        if ($subscriptionId !== null) {
            $body['sim'] = ['subscription_id' => $subscriptionId];
        }
        return $this->request('POST', '/sms/schedule', $body);
    }

    public function messages(int $limit = 50, int $offset = 0): array
    {
        return $this->request('GET', '/sms/inbox', null, ['limit' => $limit, 'offset' => $offset]);
    }

    public function message(string $messageId): array
    {
        return $this->request('GET', '/sms/messages/' . rawurlencode($messageId));
    }

    public function cancel(string $messageId): array
    {
        return $this->request('POST', '/sms/messages/' . rawurlencode($messageId) . '/cancel');
    }

    /** Refused with 409 for SEND_OUTCOME_UNKNOWN: resending could duplicate the SMS. */
    public function retry(string $messageId): array
    {
        return $this->request('POST', '/sms/messages/' . rawurlencode($messageId) . '/retry');
    }

    public function templates(): array
    {
        return $this->request('GET', '/sms/templates');
    }

    // ----------------------------------------------------------------- calls

    public function dial(string $to, ?int $subscriptionId = null, bool $speaker = false): array
    {
        $body = ['to' => $to, 'speaker' => $speaker];
        if ($subscriptionId !== null) {
            $body['sim'] = ['subscription_id' => $subscriptionId];
        }
        return $this->request('POST', '/calls/dial', $body);
    }

    public function activeCalls(): array
    {
        return $this->request('GET', '/calls/active');
    }

    /** $action: answer | reject | hangup | hold | resume | dtmf */
    public function callAction(string $callId, string $action, ?string $digits = null): array
    {
        $body = $digits === null ? null : ['digits' => $digits];
        return $this->request('POST', '/calls/' . rawurlencode($callId) . '/' . $action, $body);
    }

    // -------------------------------------------------------------- settings

    public function settings(): array
    {
        return $this->request('GET', '/settings');
    }

    /**
     * A flat `['key' => value]` map. Only five keys are writable; the rest come
     * back in `rejected` with a reason.
     */
    public function updateSettings(array $values): array
    {
        return $this->request('PATCH', '/settings', $values);
    }

    public function statistics(): array
    {
        return $this->request('GET', '/statistics/overview');
    }

    // ---------------------------------------------------------------- backup

    /**
     * Returns `['format','size_bytes','created_at','payload_base64']`.
     * Store `payload_base64` verbatim: it is the encrypted `OSGB1` envelope.
     */
    public function exportBackup(string $passphrase): array
    {
        return $this->request('POST', '/backup/export', ['passphrase' => $passphrase]);
    }

    public function restoreBackup(string $payloadBase64, string $passphrase): array
    {
        return $this->request('POST', '/backup/restore', [
            'passphrase' => $passphrase,
            'payload_base64' => $payloadBase64,
        ]);
    }

    // -------------------------------------------------------------- webhooks

    /** The exact hex HMAC the gateway sends in `X-OSG-Signature`. */
    public static function signBody(string $secret, int $timestamp, string $body): string
    {
        return hash_hmac('sha256', $timestamp . '.' . $body, $secret);
    }

    /**
     * Verify a delivery. Pass the raw body. Remember `X-OSG-Delivery` after a
     * successful check so a replay inside the window is not processed twice.
     */
    public static function verifyWebhook(
        string $secret,
        array $headers,
        string $body,
        ?int $now = null,
        int $window = self::REPLAY_WINDOW_SECONDS
    ): bool {
        $lower = [];
        foreach ($headers as $name => $value) {
            $lower[strtolower($name)] = $value;
        }
        $header = $lower['x-osg-signature'] ?? null;
        if ($header === null) {
            return false;
        }
        $parts = [];
        foreach (explode(',', $header) as $piece) {
            $index = strpos($piece, '=');
            if ($index !== false) {
                $parts[trim(substr($piece, 0, $index))] = trim(substr($piece, $index + 1));
            }
        }
        if (!isset($parts['t'], $parts['v1']) || !ctype_digit($parts['t'])) {
            return false;
        }
        $timestamp = (int) $parts['t'];
        $current = $now ?? time();
        if (abs($current - $timestamp) > $window) {
            return false;
        }
        return hash_equals(self::signBody($secret, $timestamp, $body), strtolower($parts['v1']));
    }
}
