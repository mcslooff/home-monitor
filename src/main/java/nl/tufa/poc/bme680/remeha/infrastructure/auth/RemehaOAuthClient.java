package nl.tufa.poc.bme680.remeha.infrastructure.auth;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaTokens;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthenticator;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure.Reason;
import nl.tufa.poc.bme680.remeha.infrastructure.api.RemehaRetryAfter;
import nl.tufa.poc.bme680.remeha.infrastructure.auth.RemehaAuthDiagnostics.CallbackPath;
import nl.tufa.poc.bme680.remeha.infrastructure.auth.RemehaAuthDiagnostics.Step;

/** Fixed provider endpoints; one flow per explicit invocation, no retry or password fallback. */
public final class RemehaOAuthClient implements RemehaAuthenticator {
	private static final String CLIENT_ID = "6ce007c6-0628-419e-88f4-bee2e6418eec";
	private static final String CALLBACK = "com.b2c.remehaapp://login-callback";
	private static final URI CALLBACK_TARGET = URI.create(CALLBACK);
	private static final String POLICY = "B2C_1A_RPSignUpSignInNewRoomV3.1";
	private static final String POLICY_PATH = "B2C_1A_RPSignUpSignInNewRoomv3.1";
	private static final URI DEFAULT_PROVIDER_BASE_URI = URI.create("https://remehalogin.bdrthermea.net/bdrb2cprod.onmicrosoft.com/");
	private static final int MAX_BYTES = 65536;
	private final URI provider;
	private final Clock clock;
	private final Duration budget;
	private final SecureRandom random = new SecureRandom();
	private final JsonMapper mapper = JsonMapper.builder(JsonFactory.builder()
			.streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(12)
					.maxStringLength(16384).maxNameLength(256).maxNumberLength(20).build())
			.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()).build();

	public RemehaOAuthClient(Clock clock) {
		this(clock, DEFAULT_PROVIDER_BASE_URI, Duration.ofSeconds(60));
	}

	// Local mock-server seam only; production origin is not configurable.
	RemehaOAuthClient(Clock clock, URI provider, Duration budget) {
		this.clock = clock;
		this.provider = provider;
		this.budget = budget;
	}

	@Override
	public RemehaTokens login(String account, String password) {
		var cookies = new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER);
		var http = client(cookies);
		var diagnostics = new RemehaAuthDiagnostics("LOGIN");
		long deadline = System.nanoTime() + budget.toNanos();
		try {
			String state = randomString(32);
			String verifier = randomString(64);
			String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
					MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
			URI authorize = endpoint("oauth2/v2.0/authorize", Map.ofEntries(
					Map.entry("response_type", "code"), Map.entry("client_id", CLIENT_ID),
					Map.entry("redirect_uri", CALLBACK),
					Map.entry("scope", "openid https://bdrb2cprod.onmicrosoft.com/iotdevice/user_impersonation offline_access"),
					Map.entry("state", state), Map.entry("code_challenge", challenge),
					Map.entry("code_challenge_method", "S256"), Map.entry("p", POLICY),
					Map.entry("brand", "remeha"), Map.entry("lang", "en"), Map.entry("nonce", randomString(32)),
					Map.entry("prompt", "login"), Map.entry("signUp", "False")));
			var page = get(http, authorize, deadline, false, diagnostics, Step.AUTHORIZE);
			int redirects = 0;
			while (page.statusCode() >= 300 && page.statusCode() < 400) {
				diagnostics.require(++redirects <= 3, "REDIRECT_LIMIT");
				diagnostics.expect("INVALID_AUTHORIZE_REDIRECT");
				authorize = authorize.resolve(page.headers().firstValue("location")
						.orElseThrow(() -> diagnostics.failure(Reason.RESPONSE, "MISSING_AUTHORIZE_LOCATION")));
				diagnostics.require(sameOrigin(authorize), "AUTHORIZE_REDIRECT_ORIGIN");
				page = get(http, authorize, deadline, false, diagnostics, Step.AUTHORIZE);
			}
			check(page, diagnostics);
			String requestId = page.headers().firstValue("x-request-id")
					.orElseThrow(() -> diagnostics.failure(Reason.RESPONSE, "MISSING_REQUEST_ID"));
			diagnostics.require(requestId.length() <= 128 && !requestId.isBlank(), "INVALID_REQUEST_ID");
			diagnostics.expect("TRANSACTION_ENCODING");
			String transaction = "StateProperties=" + Base64.getUrlEncoder().withoutPadding()
					.encodeToString(mapper.writeValueAsBytes(Map.of("TID", requestId)));
			String csrf = cookies.getCookieStore().getCookies().stream()
					.filter(c -> "x-ms-cpim-csrf".equals(c.getName())).findFirst()
					.orElseThrow(() -> diagnostics.failure(Reason.RESPONSE, "MISSING_CSRF_COOKIE")).getValue();
			diagnostics.require(!csrf.isBlank() && csrf.length() <= 4096, "INVALID_CSRF_COOKIE");
			var login = exchange(http, HttpRequest.newBuilder(endpoint(POLICY_PATH + "/SelfAsserted",
					Map.of("tx", transaction, "p", POLICY_PATH)))
					.header("x-csrf-token", csrf).header("Content-Type", "application/x-www-form-urlencoded")
					.POST(HttpRequest.BodyPublishers.ofString(form(Map.of(
							"request_type", "RESPONSE", "signInName", account, "password", password)))),
					deadline, true, diagnostics, Step.CREDENTIALS);
			check(login, diagnostics);
			var loginStatus = json(login, diagnostics).path("status");
			diagnostics.require(loginStatus.isString(), "MISSING_OR_INVALID_LOGIN_STATUS");
			if (!"200".equals(loginStatus.asString())) {
				throw diagnostics.failure(Reason.AUTHENTICATION, "CREDENTIALS_REJECTED");
			}
			var confirmed = get(http, endpoint(POLICY_PATH + "/api/CombinedSigninAndSignup/confirmed",
					Map.of("rememberMe", "false", "csrf_token", csrf, "tx", transaction, "p", POLICY_PATH)),
					deadline, false, diagnostics, Step.CONFIRMATION);
			if (confirmed.statusCode() != 302 && confirmed.statusCode() != 303) {
				check(confirmed, diagnostics);
				throw diagnostics.failure(Reason.RESPONSE, "EXPECTED_CALLBACK_REDIRECT");
			}
			diagnostics.expect("INVALID_CALLBACK_URI");
			var callback = URI.create(confirmed.headers().firstValue("location")
					.orElseThrow(() -> diagnostics.failure(Reason.RESPONSE, "MISSING_CALLBACK_LOCATION")));
			validateCallbackTarget(callback, diagnostics);
			var query = query(callback.getRawQuery(), diagnostics);
			diagnostics.require(state.equals(query.get("state")), "CALLBACK_STATE_MISMATCH");
			String code = query.get("code");
			diagnostics.require(code != null && !code.isBlank() && code.length() <= 16384, "MISSING_OR_INVALID_CODE");
			var tokens = token(http, Map.of("grant_type", "authorization_code", "code", code,
					"redirect_uri", CALLBACK, "code_verifier", verifier, "client_id", CLIENT_ID), null, deadline, diagnostics);
			diagnostics.completed();
			return tokens;
		} catch (RemehaAuthFailure failure) {
			diagnostics.failed(failure);
			throw failure;
		} catch (Exception failure) {
			var safe = new RemehaAuthFailure(Reason.RESPONSE);
			diagnostics.failed(safe);
			throw safe;
		} finally {
			cookies.getCookieStore().removeAll();
			http.shutdownNow();
		}
	}

	// Policy-only seam: never follow the callback or log its URI/query/fragment values.
	static void validateCallbackTarget(URI callback, RemehaAuthDiagnostics diagnostics) {
		String rawPath = callback.getRawPath();
		CallbackPath path = rawPath == null || rawPath.isEmpty() ? CallbackPath.EMPTY
				: "/".equals(rawPath) ? CallbackPath.ROOT : CallbackPath.OTHER;
		boolean schemeMatches = CALLBACK_TARGET.getScheme().equals(callback.getScheme());
		boolean authorityMatches = CALLBACK_TARGET.getRawAuthority().equals(callback.getRawAuthority());
		boolean fragmentPresent = callback.getRawFragment() != null;
		diagnostics.callback(schemeMatches, authorityMatches, path, fragmentPresent);
		diagnostics.require(schemeMatches, "CALLBACK_SCHEME_MISMATCH");
		diagnostics.require(authorityMatches, "CALLBACK_AUTHORITY_MISMATCH");
		diagnostics.require(path != CallbackPath.OTHER, "CALLBACK_PATH_NOT_EMPTY_OR_ROOT");
		diagnostics.require(!fragmentPresent, "CALLBACK_FRAGMENT_PRESENT");
	}

	@Override
	public RemehaTokens refresh(String refreshToken) {
		var http = client(new CookieManager(null, CookiePolicy.ACCEPT_NONE));
		var diagnostics = new RemehaAuthDiagnostics("REFRESH");
		try {
			var tokens = token(http, Map.of("grant_type", "refresh_token", "refresh_token", refreshToken,
					"client_id", CLIENT_ID), refreshToken, System.nanoTime() + budget.toNanos(), diagnostics);
			diagnostics.completed();
			return tokens;
		} catch (RemehaAuthFailure failure) {
			diagnostics.failed(failure);
			throw failure;
		} catch (Exception failure) {
			var safe = new RemehaAuthFailure(Reason.RESPONSE);
			diagnostics.failed(safe);
			throw safe;
		} finally {
			http.shutdownNow();
		}
	}

	private RemehaTokens token(HttpClient http, Map<String, String> fields, String oldRefresh, long deadline,
			RemehaAuthDiagnostics diagnostics) {
		var requestedAt = clock.instant();
		var response = exchange(http, HttpRequest.newBuilder(endpoint("oauth2/v2.0/token", Map.of("p", POLICY)))
				.header("Content-Type", "application/x-www-form-urlencoded")
				.POST(HttpRequest.BodyPublishers.ofString(form(fields))), deadline, true, diagnostics, Step.TOKEN);
		check(response, diagnostics);
		var json = json(response, diagnostics);
		diagnostics.require("Bearer".equalsIgnoreCase(text(json, "token_type", diagnostics)), "INVALID_TOKEN_TYPE");
		String access = text(json, "access_token", diagnostics);
		var refresh = json.path("refresh_token");
		String nextRefresh = refresh.isMissingNode() ? oldRefresh : text(json, "refresh_token", diagnostics);
		diagnostics.require(nextRefresh != null && !nextRefresh.isBlank(), "MISSING_REFRESH_TOKEN");
		var expiry = json.path("expires_in");
		diagnostics.require(expiry.isIntegralNumber() || expiry.isString() && expiry.asString().matches("[0-9]{1,5}"),
				"INVALID_EXPIRY_TYPE");
		diagnostics.expect("INVALID_EXPIRY_VALUE");
		long seconds = Long.parseLong(expiry.asString());
		diagnostics.require(seconds > 60 && seconds <= 86400, "EXPIRY_OUT_OF_RANGE");
		diagnostics.expect("INVALID_TOKEN_VALUES");
		return new RemehaTokens(access, nextRefresh, requestedAt.plusSeconds(seconds));
	}

	private HttpClient client(CookieManager cookies) {
		return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
				.followRedirects(HttpClient.Redirect.NEVER).cookieHandler(cookies).build();
	}

	private HttpResponse<byte[]> get(HttpClient http, URI uri, long deadline, boolean body,
			RemehaAuthDiagnostics diagnostics, Step step) {
		return exchange(http, HttpRequest.newBuilder(uri).GET(), deadline, body, diagnostics, step);
	}

	private HttpResponse<byte[]> exchange(HttpClient http, HttpRequest.Builder request, long deadline, boolean body,
			RemehaAuthDiagnostics diagnostics, Step step) {
		diagnostics.request(step);
		CompletableFuture<HttpResponse<byte[]>> pending = null;
		try {
			long remaining = deadline - System.nanoTime();
			if (remaining <= 0) {
				throw diagnostics.failure(Reason.TRANSPORT, "BUDGET_EXHAUSTED");
			}
			pending = http.sendAsync(request.timeout(Duration.ofNanos(remaining)).build(), info -> {
				diagnostics.headers(info);
				return body && info.statusCode() == 200 ? new LimitedBody() : new HeaderOnlyBody();
			});
			var response = pending.get(remaining, TimeUnit.NANOSECONDS);
			diagnostics.response(response);
			return response;
		} catch (RemehaAuthFailure failure) {
			throw failure;
		} catch (Exception failure) {
			if (pending != null) {
				pending.cancel(true);
			}
			if (failure instanceof InterruptedException) {
				Thread.currentThread().interrupt();
			}
			throw diagnostics.transport(failure);
		}
	}

	private JsonNode json(HttpResponse<byte[]> response, RemehaAuthDiagnostics diagnostics) {
		diagnostics.expect("INVALID_JSON");
		var root = mapper.readTree(response.body());
		diagnostics.require(root != null && root.isObject(), "EXPECTED_JSON_OBJECT");
		return root;
	}

	private String text(JsonNode root, String field, RemehaAuthDiagnostics diagnostics) {
		var value = root.path(field);
		// field is a source-code constant, never a provider-supplied property name/value.
		diagnostics.require(value.isString() && !value.asString().isBlank(), "MISSING_OR_INVALID_" + field);
		return value.asString();
	}

	private URI endpoint(String path, Map<String, String> params) {
		return URI.create(provider.resolve(path) + "?" + form(params));
	}

	private String form(Map<String, String> params) {
		return params.entrySet().stream().map(e -> encode(e.getKey()) + "=" + encode(e.getValue()))
				.collect(Collectors.joining("&"));
	}

	private String encode(String text) {
		return URLEncoder.encode(text, StandardCharsets.UTF_8);
	}

	private Map<String, String> query(String query, RemehaAuthDiagnostics diagnostics) {
		diagnostics.require(query != null && query.length() <= 32768, "MISSING_OR_OVERSIZED_CALLBACK_QUERY");
		diagnostics.expect("INVALID_CALLBACK_QUERY");
		var result = new HashMap<String, String>();
		for (String part : query.split("&")) {
			var pair = part.split("=", 2);
			diagnostics.require(pair.length == 2, "INVALID_CALLBACK_PARAMETER");
			String key = URLDecoder.decode(pair[0], StandardCharsets.UTF_8);
			String value = URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
			diagnostics.require(result.putIfAbsent(key, value) == null, "DUPLICATE_CALLBACK_PARAMETER");
		}
		return result;
	}

	private String randomString(int size) {
		byte[] bytes = new byte[size];
		random.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	private boolean sameOrigin(URI uri) {
		return provider.getScheme().equals(uri.getScheme()) && provider.getRawAuthority().equals(uri.getRawAuthority());
	}

	private void check(HttpResponse<?> response, RemehaAuthDiagnostics diagnostics) {
		int status = response.statusCode();
		if (status == 400 || status == 401 || status == 403) {
			throw diagnostics.failure(Reason.AUTHENTICATION, "HTTP_REJECTED");
		}
		if (status == 429 || status >= 500) {
			diagnostics.expect("HTTP_UNAVAILABLE");
			throw new RemehaAuthFailure(Reason.REMOTE, RemehaRetryAfter.parse(
					response.headers().firstValue("Retry-After").orElse(null), clock.instant()));
		}
		diagnostics.require(status == 200, "UNEXPECTED_HTTP_STATUS");
	}

	private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
		private final HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
		private Flow.Subscription subscription;
		private long size;
		private boolean exceeded;

		@Override
		public CompletionStage<byte[]> getBody() {
			return delegate.getBody();
		}

		@Override
		public void onSubscribe(Flow.Subscription value) {
			subscription = value;
			delegate.onSubscribe(value);
		}

		@Override
		public void onNext(List<ByteBuffer> buffers) {
			if (exceeded) {
				return;
			}
			for (var buffer : buffers) {
				size += buffer.remaining();
			}
			if (size > MAX_BYTES) {
				exceeded = true;
				subscription.cancel();
				delegate.onError(new RemehaAuthDiagnostics.ResponseLimitException());
			} else {
				delegate.onNext(buffers);
			}
		}

		@Override
		public void onError(Throwable error) {
			if (!exceeded) {
				delegate.onError(error);
			}
		}

		@Override
		public void onComplete() {
			if (!exceeded) {
				delegate.onComplete();
			}
		}
	}

	private static final class HeaderOnlyBody implements HttpResponse.BodySubscriber<byte[]> {
		@Override
		public CompletionStage<byte[]> getBody() {
			return CompletableFuture.completedFuture(new byte[0]);
		}

		@Override
		public void onSubscribe(Flow.Subscription subscription) {
			subscription.cancel();
		}

		@Override
		public void onNext(List<ByteBuffer> buffers) {
			// No provider HTML or error body is consumed.
		}

		@Override
		public void onError(Throwable error) {
			// Status and headers suffice; no underlying exception is exposed.
		}

		@Override
		public void onComplete() {
			// Already complete on headers.
		}
	}
}
