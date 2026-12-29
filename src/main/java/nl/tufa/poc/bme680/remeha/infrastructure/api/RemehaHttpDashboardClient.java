package nl.tufa.poc.bme680.remeha.infrastructure.api;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;

import nl.tufa.poc.bme680.remeha.domain.model.RemehaDashboard;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure.Reason;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaDashboardClient;

/** Fixed HTTPS origin, dashboard GET only, no redirects/retries/cookies or error-body consumption. */
public final class RemehaHttpDashboardClient implements RemehaDashboardClient {
	private static final URI PROVIDER = URI.create("https://api.bdrthermea.net/Mobile/api/homes/dashboard");
	// Public application subscription identifier from the upstream wire contract, not an account credential.
	private static final String SUBSCRIPTION = "df605c5470d846fc91e848b1cc653ddf";
	private static final int MAX_BYTES = 1024 * 1024;
	private final URI endpoint;
	private final Duration budget;
	private final RemehaResponseReader reader = new RemehaResponseReader();

	public RemehaHttpDashboardClient() {
		this(PROVIDER, Duration.ofSeconds(15));
	}

	// Local permitted-operation fixture seam only; production origin is not configurable.
	RemehaHttpDashboardClient(URI endpoint, Duration budget) {
		this.endpoint = endpoint;
		this.budget = budget;
	}

	@Override
	public RemehaDashboard dashboard(String accessToken, Instant collectedAt) {
		var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
				.followRedirects(HttpClient.Redirect.NEVER).build();
		CompletableFuture<HttpResponse<byte[]>> pending = null;
		try {
			var request = HttpRequest.newBuilder(URI.create(endpoint + "?t=" + collectedAt.getEpochSecond()))
					.timeout(budget).header("Authorization", "Bearer " + accessToken)
					.header("Ocp-Apim-Subscription-Key", SUBSCRIPTION)
					.header("Accept", "application/json").header("Cache-Control", "no-cache").GET().build();
			pending = http.sendAsync(request, info -> info.statusCode() == 200 ? new LimitedBody() : new HeaderOnlyBody());
			var response = pending.get(budget.toNanos(), TimeUnit.NANOSECONDS);
			check(response.statusCode(), response.headers().firstValue("Retry-After").orElse(null), Instant.now());
			try {
				return reader.dashboard(response.body(), collectedAt);
			} catch (InvalidRemehaResponseException failure) {
				throw new RemehaCollectionFailure(Reason.RESPONSE);
			}
		} catch (RemehaCollectionFailure failure) {
			throw failure;
		} catch (Exception failure) {
			if (failure instanceof ExecutionException && failure.getCause() instanceof RemehaCollectionFailure safe) {
				throw safe;
			}
			if (failure instanceof InterruptedException) {
				Thread.currentThread().interrupt();
			}
			throw new RemehaCollectionFailure(Reason.TRANSPORT);
		} finally {
			if (pending != null && !pending.isDone()) {
				pending.cancel(true);
			}
			http.shutdownNow();
		}
	}

	/** Policy-only test seam. No token refresh or extra request after a rejected response. */
	static void check(int status, String retryAfter, Instant now) {
		if (status == 401 || status == 403) {
			throw new RemehaCollectionFailure(Reason.AUTHENTICATION);
		}
		if (status == 429 || status >= 500) {
			throw new RemehaCollectionFailure(status == 429 ? Reason.RATE_LIMIT : Reason.REMOTE,
					RemehaRetryAfter.parse(retryAfter, now));
		}
		if (status != 200) {
			throw new RemehaCollectionFailure(Reason.RESPONSE);
		}
	}

	static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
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
				delegate.onError(new RemehaCollectionFailure(Reason.RESPONSE));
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
		public void onNext(List<ByteBuffer> buffers) { }

		@Override
		public void onError(Throwable error) { }

		@Override
		public void onComplete() { }
	}
}
