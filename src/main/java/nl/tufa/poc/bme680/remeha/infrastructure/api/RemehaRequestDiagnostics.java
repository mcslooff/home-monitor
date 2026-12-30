package nl.tufa.poc.bme680.remeha.infrastructure.api;

import java.io.IOException;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.SSLException;

import lombok.extern.slf4j.Slf4j;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyRequest;
import nl.tufa.poc.bme680.remeha.domain.model.RemehaEnergyResponse.Granularity;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaCollectionFailure;

/** Deliberately cannot accept URI, token, body, appliance/source ID, raw header or exception message as a log value. */
@Slf4j
final class RemehaRequestDiagnostics {
	enum Operation { DASHBOARD, ENERGY }
	enum ContentKind { JSON, HTML, MISSING, OTHER }
	enum Detail { HTTP_STATUS, TIMEOUT, DNS, CONNECT, TLS, IO, INTERRUPTED, BODY_LIMIT, HTTP_CLIENT_FAILURE }
	private final UUID attempt = UUID.randomUUID();
	private final Operation operation;
	private final Granularity granularity;
	private final Instant from;
	private final Instant to;
	private final long started = System.nanoTime();
	private final AtomicBoolean reported = new AtomicBoolean();
	private volatile int status;
	private volatile ContentKind contentKind = ContentKind.MISSING;
	private volatile long bodyBytes = -1;

	private RemehaRequestDiagnostics(Operation operation, Granularity granularity, Instant from, Instant to) {
		this.operation = operation;
		this.granularity = granularity;
		this.from = from;
		this.to = to;
	}

	static RemehaRequestDiagnostics dashboard() {
		return new RemehaRequestDiagnostics(Operation.DASHBOARD, null, null, null);
	}

	static RemehaRequestDiagnostics energy(RemehaEnergyRequest request) {
		return new RemehaRequestDiagnostics(Operation.ENERGY, request.granularity(), request.from(), request.to());
	}

	void headers(HttpResponse.ResponseInfo info) {
		status = info.statusCode();
		String type = info.headers().firstValue("content-type").orElse("").toLowerCase(Locale.ROOT);
		contentKind = type.startsWith("application/json") ? ContentKind.JSON : type.startsWith("text/html") ? ContentKind.HTML
				: type.isEmpty() ? ContentKind.MISSING : ContentKind.OTHER;
		if (status != 200) {
			bodyBytes = 0; // Error bodies deliberately remain unread.
		}
	}

	void bodyBytes(long bytes) {
		bodyBytes = bytes;
	}

	void failed(RemehaCollectionFailure failure, Detail detail, long budgetMillis) {
		if (reported.compareAndSet(false, true)) {
			log.warn("Remeha request attempt={} operation={} granularity={} event=failed phase=HTTP reason={} detail={} "
							+ "http_status={} content_kind={} body_bytes={} max_bytes=1048576 budget_ms={} retry_at={} "
							+ "request_from={} request_to={} elapsed_ms={}",
					attempt, operation, granularity, failure.reason(), detail, status, contentKind, bodyBytes,
					budgetMillis, failure.retryAt(), from, to, elapsed());
		}
	}

	void decodeFailed(InvalidRemehaResponseException failure) {
		if (reported.compareAndSet(false, true)) {
			log.warn("Remeha request attempt={} operation={} granularity={} event=failed phase=DECODE reason=RESPONSE "
							+ "detail={} field={} kind={} actual={} limit={} http_status={} content_kind={} body_bytes={} "
							+ "request_from={} request_to={} elapsed_ms={}",
					attempt, operation, granularity, failure.code(), failure.field(), failure.kind(), failure.actual(),
					failure.limit(), status, contentKind, bodyBytes, from, to, elapsed());
		}
	}

	void completed() {
		log.debug("Remeha request attempt={} operation={} granularity={} event=completed http_status={} body_bytes={} elapsed_ms={}",
				attempt, operation, granularity, status, bodyBytes, elapsed());
	}

	static Detail transportDetail(Throwable failure) {
		for (int depth = 0; failure != null && depth < 8; depth++, failure = failure.getCause()) {
			if (failure instanceof TimeoutException || failure instanceof HttpTimeoutException
					|| failure instanceof java.net.SocketTimeoutException) {
				return Detail.TIMEOUT;
			}
			if (failure instanceof InterruptedException) {
				return Detail.INTERRUPTED;
			}
			if (failure instanceof UnknownHostException) {
				return Detail.DNS;
			}
			if (failure instanceof ConnectException) {
				// A deeper cause may identify DNS resolution; inspect it before the generic connection category.
				Throwable cause = failure.getCause();
				for (int nested = 0; cause != null && nested < 4; nested++, cause = cause.getCause()) {
					if (cause instanceof UnknownHostException || cause instanceof java.nio.channels.UnresolvedAddressException) {
						return Detail.DNS;
					}
				}
				return Detail.CONNECT;
			}
			if (failure instanceof SSLException) {
				return Detail.TLS;
			}
			if (failure instanceof IOException) {
				return Detail.IO;
			}
		}
		return Detail.HTTP_CLIENT_FAILURE;
	}

	private long elapsed() {
		return (System.nanoTime() - started) / 1_000_000;
	}
}
