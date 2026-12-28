package nl.tufa.poc.bme680.remeha.infrastructure.auth;

import java.io.IOException;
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

/** Fixed provider endpoints; one flow per explicit invocation, no retry or password fallback. */
public final class RemehaOAuthClient implements RemehaAuthenticator {
	private static final String CLIENT_ID = "6ce007c6-0628-419e-88f4-bee2e6418eec";
	private static final String CALLBACK = "com.b2c.remehaapp://login-callback";
	private static final String POLICY = "B2C_1A_RPSignUpSignInNewRoomV3.1";
	private static final String POLICY_PATH = "B2C_1A_RPSignUpSignInNewRoomv3.1";
	private static final URI PROVIDER = URI.create("https://remehalogin.bdrthermea.net/bdrb2cprod.onmicrosoft.com/");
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
		this(clock, PROVIDER, Duration.ofSeconds(60));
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
			var page = get(http, authorize, deadline, false);
			int redirects = 0;
			while (page.statusCode() >= 300 && page.statusCode() < 400) {
				require(++redirects <= 3);
				authorize = authorize.resolve(page.headers().firstValue("location").orElseThrow());
				require(sameOrigin(authorize));
				page = get(http, authorize, deadline, false);
			}
			check(page.statusCode());
			String requestId = page.headers().firstValue("x-request-id").orElseThrow();
			require(requestId.length() <= 128 && !requestId.isBlank());
			String transaction = "StateProperties=" + Base64.getUrlEncoder().withoutPadding()
					.encodeToString(mapper.writeValueAsBytes(Map.of("TID", requestId)));
			String csrf = cookies.getCookieStore().getCookies().stream()
					.filter(c -> "x-ms-cpim-csrf".equals(c.getName())).findFirst().orElseThrow().getValue();
			require(!csrf.isBlank() && csrf.length() <= 4096);
			var login = exchange(http, HttpRequest.newBuilder(endpoint(POLICY_PATH + "/SelfAsserted",
					Map.of("tx", transaction, "p", POLICY_PATH)))
					.header("x-csrf-token", csrf).header("Content-Type", "application/x-www-form-urlencoded")
					.POST(HttpRequest.BodyPublishers.ofString(form(Map.of(
							"request_type", "RESPONSE", "signInName", account, "password", password)))), deadline, true);
			check(login.statusCode());
			if (!"200".equals(json(login).path("status").asString())) {
				throw new RemehaAuthFailure(Reason.AUTHENTICATION);
			}
			var confirmed = get(http, endpoint(POLICY_PATH + "/api/CombinedSigninAndSignup/confirmed",
					Map.of("rememberMe", "false", "csrf_token", csrf, "tx", transaction, "p", POLICY_PATH)), deadline, false);
			if (confirmed.statusCode() != 302 && confirmed.statusCode() != 303) {
				check(confirmed.statusCode());
				throw new RemehaAuthFailure(Reason.RESPONSE);
			}
			var callback = URI.create(confirmed.headers().firstValue("location").orElseThrow());
			require(CALLBACK.equals(callback.getScheme() + "://" + callback.getRawAuthority())
					&& (callback.getRawPath() == null || callback.getRawPath().isEmpty()) && callback.getRawFragment() == null);
			var query = query(callback.getRawQuery());
			require(state.equals(query.get("state")));
			String code = query.get("code");
			require(code != null && !code.isBlank() && code.length() <= 16384);
			return token(http, Map.of("grant_type", "authorization_code", "code", code,
					"redirect_uri", CALLBACK, "code_verifier", verifier, "client_id", CLIENT_ID), null, deadline);
		} catch (RemehaAuthFailure failure) {
			throw failure;
		} catch (Exception failure) {
			throw new RemehaAuthFailure(Reason.RESPONSE);
		} finally {
			cookies.getCookieStore().removeAll();
			http.shutdownNow();
		}
	}

	@Override
	public RemehaTokens refresh(String refreshToken) {
		var http = client(new CookieManager(null, CookiePolicy.ACCEPT_NONE));
		try {
			return token(http, Map.of("grant_type", "refresh_token", "refresh_token", refreshToken,
					"client_id", CLIENT_ID), refreshToken, System.nanoTime() + budget.toNanos());
		} catch (RemehaAuthFailure failure) {
			throw failure;
		} catch (Exception failure) {
			throw new RemehaAuthFailure(Reason.RESPONSE);
		} finally {
			http.shutdownNow();
		}
	}

	private RemehaTokens token(HttpClient http, Map<String, String> fields, String oldRefresh, long deadline) {
		var requestedAt = clock.instant();
		var response = exchange(http, HttpRequest.newBuilder(endpoint("oauth2/v2.0/token", Map.of("p", POLICY)))
				.header("Content-Type", "application/x-www-form-urlencoded")
				.POST(HttpRequest.BodyPublishers.ofString(form(fields))), deadline, true);
		check(response.statusCode());
		var json = json(response);
		require("Bearer".equalsIgnoreCase(text(json, "token_type")));
		String access = text(json, "access_token");
		var refresh = json.path("refresh_token");
		String nextRefresh = refresh.isMissingNode() ? oldRefresh : text(json, "refresh_token");
		var expiry = json.path("expires_in");
		require(expiry.isIntegralNumber() || expiry.isString() && expiry.asString().matches("[0-9]{1,5}"));
		long seconds = Long.parseLong(expiry.asString());
		require(seconds > 60 && seconds <= 86400);
		return new RemehaTokens(access, nextRefresh, requestedAt.plusSeconds(seconds));
	}

	private HttpClient client(CookieManager cookies) {
		return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
				.followRedirects(HttpClient.Redirect.NEVER).cookieHandler(cookies).build();
	}

	private HttpResponse<byte[]> get(HttpClient http, URI uri, long deadline, boolean body) {
		return exchange(http, HttpRequest.newBuilder(uri).GET(), deadline, body);
	}

	private HttpResponse<byte[]> exchange(HttpClient http, HttpRequest.Builder request, long deadline, boolean body) {
		CompletableFuture<HttpResponse<byte[]>> pending = null;
		try {
			long remaining = deadline - System.nanoTime();
			if (remaining <= 0) {
				throw new RemehaAuthFailure(Reason.TRANSPORT);
			}
			pending = http.sendAsync(request.timeout(Duration.ofNanos(remaining)).build(),
					info -> body && info.statusCode() == 200 ? new LimitedBody()
							: new HeaderOnlyBody());
			return pending.get(remaining, TimeUnit.NANOSECONDS);
		} catch (Exception failure) {
			if (pending != null) {
				pending.cancel(true);
			}
			if (failure instanceof InterruptedException) {
				Thread.currentThread().interrupt();
			}
			throw new RemehaAuthFailure(Reason.TRANSPORT);
		}
	}

	private JsonNode json(HttpResponse<byte[]> response) {
		var root = mapper.readTree(response.body());
		require(root != null && root.isObject());
		return root;
	}

	private String text(JsonNode root, String field) {
		var value = root.path(field);
		require(value.isString() && !value.asString().isBlank());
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

	private Map<String, String> query(String query) {
		require(query != null && query.length() <= 32768);
		var result = new HashMap<String, String>();
		for (String part : query.split("&")) {
			var pair = part.split("=", 2);
			require(pair.length == 2);
			String key = URLDecoder.decode(pair[0], StandardCharsets.UTF_8);
			String value = URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
			require(result.putIfAbsent(key, value) == null);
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

	private void check(int status) {
		if (status == 400 || status == 401 || status == 403) {
			throw new RemehaAuthFailure(Reason.AUTHENTICATION);
		}
		if (status == 429 || status >= 500) {
			throw new RemehaAuthFailure(Reason.REMOTE);
		}
		require(status == 200);
	}

	private void require(boolean valid) {
		if (!valid) {
			throw new RemehaAuthFailure(Reason.RESPONSE);
		}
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
				delegate.onError(new IOException("Remeha response limit exceeded"));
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
