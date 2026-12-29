package nl.tufa.poc.bme680.remeha.infrastructure.auth;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

import lombok.extern.slf4j.Slf4j;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure;
import nl.tufa.poc.bme680.remeha.domain.port.RemehaAuthFailure.Reason;

/** Per invocation, allowlisted metadata only. Never pass provider/request text or an exception to the logger. */
@Slf4j
final class RemehaAuthDiagnostics {
	enum Step { AUTHORIZE, CREDENTIALS, CONFIRMATION, TOKEN }
	enum CallbackPath { EMPTY, ROOT, OTHER }

	private final String attempt = UUID.randomUUID().toString();
	private final String operation;
	private final long started = System.nanoTime();
	private Step step;
	private volatile int status;
	private String detail = "UNEXPECTED_FAILURE";

	RemehaAuthDiagnostics(String operation) {
		this.operation = operation;
	}

	void request(Step next) {
		step = next;
		status = 0;
		detail = "REQUEST";
		log.info("Remeha auth attempt={} operation={} step={} event=request", attempt, operation, step);
	}

	void headers(HttpResponse.ResponseInfo response) {
		status = response.statusCode();
		String type = response.headers().firstValue("content-type").orElse("").toLowerCase(Locale.ROOT);
		String kind = type.startsWith("application/json") ? "JSON"
				: type.startsWith("text/html") ? "HTML" : type.isEmpty() ? "MISSING" : "OTHER";
		log.info("Remeha auth attempt={} operation={} step={} event=headers http_status={} content_kind={}",
				attempt, operation, step, status, kind);
	}

	void response(HttpResponse<byte[]> response) {
		log.info("Remeha auth attempt={} operation={} step={} event=response http_status={} body_bytes={}",
				attempt, operation, step, status, response.body().length);
		detail = "UNEXPECTED_RESPONSE";
	}

	void callback(boolean schemeMatches, boolean authorityMatches, CallbackPath path, boolean fragmentPresent) {
		log.info("Remeha auth attempt={} operation={} step={} event=callback scheme_matches={} authority_matches={} "
						+ "path_kind={} fragment_present={}",
				attempt, operation, step, schemeMatches, authorityMatches, path, fragmentPresent);
	}

	void expect(String expected) {
		detail = expected;
	}

	void require(boolean valid, String explanation) {
		if (!valid) {
			throw failure(Reason.RESPONSE, explanation);
		}
	}

	RemehaAuthFailure failure(Reason reason, String explanation) {
		detail = explanation;
		return new RemehaAuthFailure(reason);
	}

	void failed(RemehaAuthFailure failure) {
		log.warn("Remeha auth attempt={} operation={} step={} event=failed http_status={} reason={} detail={} elapsed_ms={}",
				attempt, operation, step, status, failure.reason(), detail, elapsed());
	}

	void completed() {
		log.info("Remeha auth attempt={} operation={} step={} event=completed elapsed_ms={}",
				attempt, operation, step, elapsed());
	}

	RemehaAuthFailure transport(Exception exception) {
		Throwable cause = exception instanceof ExecutionException ? exception.getCause() : exception;
		String category = cause instanceof TimeoutException || cause instanceof HttpTimeoutException ? "TIMEOUT"
				: cause instanceof InterruptedException ? "INTERRUPTED"
				: cause instanceof ResponseLimitException ? "BODY_TOO_LARGE"
				: cause instanceof IOException ? "IO_ERROR" : "HTTP_CLIENT_FAILURE";
		return failure(Reason.TRANSPORT, category);
	}

	private long elapsed() {
		return (System.nanoTime() - started) / 1_000_000;
	}

	static final class ResponseLimitException extends IOException {
		private static final long serialVersionUID = 1L;
	}
}
