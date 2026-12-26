package nl.tufa.poc.bme680.weather.infrastructure.knmi;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

import nl.tufa.poc.bme680.weather.domain.model.WeatherObservation;
import nl.tufa.poc.bme680.weather.domain.model.WeatherParameter;
import nl.tufa.poc.bme680.weather.domain.port.WeatherReadClient;
import nl.tufa.poc.bme680.weather.domain.port.WeatherReadFailure;
import nl.tufa.poc.bme680.weather.domain.port.WeatherReadFailure.Reason;

/** One request per invocation; the caller must schedule, never sleep/retry in this adapter. */
public final class KnmiEdrClient implements WeatherReadClient, AutoCloseable {
	static final URI DEFAULT_ENDPOINT = URI.create("https://api.dataplatform.knmi.nl/edr/v1/collections/"
			+ "10-minute-in-situ-meteorological-observations/locations/" + KnmiCoverageReader.STATION);
	static final int MAX_BYTES = 1_048_576;
	static final Duration MIN_INTERVAL = Duration.ofMinutes(3);
	private static final String PARAMETERS = Arrays.stream(WeatherParameter.values())
			.map(Enum::name).collect(Collectors.joining(","));
	private final boolean enabled;
	private final Path keyFile;
	private final Clock clock;
	private final HttpClient http;
	private final URI endpoint;
	private final Duration requestTimeout;
	private final LongSupplier ticker;
	private final KnmiCoverageReader reader = new KnmiCoverageReader();
	private final ReentrantLock lock = new ReentrantLock();
	private Instant nextAttempt = Instant.MIN;
	private int failures;
	private boolean authenticationFailed;
	private long pauseStarted;
	private long pauseNanos;

	public KnmiEdrClient(boolean enabled, Path keyFile, Clock clock) {
		this(enabled, keyFile, clock, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
				.followRedirects(HttpClient.Redirect.NEVER).build(), DEFAULT_ENDPOINT, Duration.ofSeconds(10), System::nanoTime);
	}

	// Non-public transport seam for local mock-server tests; production URL is not configurable.
	KnmiEdrClient(boolean enabled, Path keyFile, Clock clock, HttpClient http, URI endpoint, Duration requestTimeout,
			LongSupplier ticker) {
		this.enabled = enabled;
		this.keyFile = keyFile;
		this.clock = clock;
		this.http = http;
		this.endpoint = endpoint;
		this.requestTimeout = requestTimeout;
		this.ticker = ticker;
	}

	@Override
	public List<WeatherObservation> read(Instant from, Instant to) {
		if (!enabled) {
			throw failure(Reason.DISABLED, null);
		}
		if (from == null || to == null || !from.isBefore(to) || Duration.between(from, to).compareTo(Duration.ofDays(1)) > 0) {
			throw failure(Reason.WINDOW, null);
		}
		if (!lock.tryLock()) {
			throw failure(Reason.BUSY, null);
		}
		try {
			Instant now = clock.instant();
			if (authenticationFailed) {
				throw failure(Reason.AUTHENTICATION, null);
			}
			long elapsed = ticker.getAsLong() - pauseStarted;
			if (now.isBefore(nextAttempt) || (pauseNanos > 0 && elapsed < pauseNanos)) {
				Instant retryAt = nextAttempt;
				if (pauseNanos > 0 && elapsed >= 0 && elapsed < pauseNanos) {
					Instant monotonicRetry = now.plusNanos(pauseNanos - elapsed);
					retryAt = retryAt.isAfter(monotonicRetry) ? retryAt : monotonicRetry;
				}
				throw failure(Reason.PAUSED, retryAt);
			}
			String key = key();
			// Reserve before I/O, including failed attempts. No burst after errors or caller retries.
			pauseUntil(now.plus(MIN_INTERVAL));
			String query = "?datetime=" + encode(from + "/" + to) + "&parameter-name=" + encode(PARAMETERS);
			HttpRequest request;
			try {
				request = HttpRequest.newBuilder(URI.create(endpoint + query)).timeout(requestTimeout)
						.header("Authorization", key).header("User-Agent", "home-monitor/KNMI-EDR")
						.header("Accept", "application/prs.coverage+json").GET().build();
			} catch (RuntimeException ex) {
				throw failure(Reason.UNCONFIGURED, null);
			}
			var response = exchange(request);
			int status = response.statusCode();
			if (status == 401 || status == 403) {
				authenticationFailed = true;
				throw new WeatherReadFailure(Reason.AUTHENTICATION, null, status);
			}
			if (status == 429 || status >= 500) {
				backoff(response.headers().firstValue("Retry-After").orElse(null));
				throw new WeatherReadFailure(Reason.REMOTE, nextAttempt, status);
			}
			if (status != 200) {
				// Includes redirects; credentials must never be forwarded to another location.
				backoff(null);
				throw new WeatherReadFailure(Reason.REMOTE, nextAttempt, status);
			}
			String contentType = response.headers().firstValue("Content-Type").orElse("").split(";")[0].strip();
			if (!"application/prs.coverage+json".equalsIgnoreCase(contentType)
					&& !"application/json".equalsIgnoreCase(contentType)) {
				backoff(null);
				throw new WeatherReadFailure(Reason.RESPONSE, nextAttempt, status);
			}
			try {
				var observations = reader.read(response.body(), from, to, clock.instant());
				failures = 0;
				// Also space attempts from completion: slow calls cannot shorten the interval.
				pauseUntil(clock.instant().plus(MIN_INTERVAL));
				return observations;
			} catch (WeatherReadFailure ex) {
				backoff(null);
				throw new WeatherReadFailure(Reason.RESPONSE, nextAttempt, status);
			}
		} finally {
			lock.unlock();
		}
	}

	private HttpResponse<byte[]> exchange(HttpRequest request) {
		CompletableFuture<HttpResponse<byte[]>> pending = null;
		try {
			pending = http.sendAsync(request, info -> info.statusCode() == 200 ? new LimitedBody() : new HeaderOnlyBody());
			// Overall deadline includes headers AND body, not just connect/response headers.
			return pending.get(requestTimeout.toMillis(), TimeUnit.MILLISECONDS);
		} catch (Exception ex) {
			if (pending != null) {
				pending.cancel(true);
			}
			if (ex instanceof InterruptedException) {
				Thread.currentThread().interrupt();
			}
			backoff(null);
			throw failure(Reason.TRANSPORT, nextAttempt);
		}
	}

	private String key() {
		if (keyFile == null) {
			throw failure(Reason.UNCONFIGURED, null);
		}
		try (var input = Files.newInputStream(keyFile)) {
			var bytes = input.readNBytes(4097);
			if (bytes.length > 4096) {
				throw failure(Reason.UNCONFIGURED, null);
			}
			var value = new String(bytes, StandardCharsets.UTF_8).strip();
			if (value.isEmpty() || value.chars().anyMatch(c -> c < 33 || c > 126)) {
				throw failure(Reason.UNCONFIGURED, null);
			}
			return value;
		} catch (IOException | SecurityException ex) {
			throw failure(Reason.UNCONFIGURED, null);
		}
	}

	private void backoff(String retryAfter) {
		failures = Math.min(failures + 1, 3);
		Instant now = clock.instant();
		Instant pause = now.plus(Duration.ofMinutes(10L << failures)); // 20, 40, 80 minutes.
		if (retryAfter != null) {
			try {
				Instant requested;
				if (retryAfter.strip().matches("[0-9]+")) {
					var seconds = new java.math.BigInteger(retryAfter.strip());
					// Overflow must not turn a very long server pause into an early retry.
					requested = seconds.bitLength() > 40 ? Instant.MAX : now.plusSeconds(seconds.longValueExact());
				} else {
					requested = ZonedDateTime.parse(retryAfter.strip(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
				}
				if (requested.isAfter(pause)) {
					pause = requested;
				}
			} catch (RuntimeException ex) {
				// Malformed header: keep the conservative local backoff.
			}
		}
		pauseUntil(pause.isAfter(nextAttempt) ? pause : nextAttempt);
	}

	private void pauseUntil(Instant time) {
		nextAttempt = time;
		pauseStarted = ticker.getAsLong();
		try {
			pauseNanos = Math.max(0, Duration.between(clock.instant(), time).toNanos());
		} catch (ArithmeticException ex) {
			pauseNanos = Long.MAX_VALUE;
		}
	}

	private String encode(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8);
	}

	private WeatherReadFailure failure(Reason reason, Instant retryAt) {
		return new WeatherReadFailure(reason, retryAt);
	}

	@Override
	public void close() {
		http.shutdownNow();
	}

	/** Error bodies are unnecessary: apply status and Retry-After even if that body stalls. */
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
			// No error payload is consumed or retained.
		}

		@Override
		public void onError(Throwable error) {
			// Status and headers suffice; deliberately do not expose the transport cause.
		}

		@Override
		public void onComplete() {
			// Header-only result was already completed.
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
				delegate.onError(new IOException("Weather response limit exceeded"));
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
}
