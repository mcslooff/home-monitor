package nl.tufa.poc.bme680.heating.infrastructure.web;

import java.io.IOException;

import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;

/** Only this bounded, on-demand report is buffered; never send a silent truncated HTML graph/table. */
@Component
@Slf4j
public class HeatingResponseBudget extends OncePerRequestFilter {
	public static final int MAX_BYTES = 1024 * 1024;

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return !request.getRequestURI().equals(request.getContextPath() + "/dashboard/heating");
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		var buffered = new ContentCachingResponseWrapper(response);
		chain.doFilter(request, buffered);
		if (buffered.getContentSize() > MAX_BYTES) {
			log.warn("Heating analysis response refused category=byte_limit bytes={}", buffered.getContentSize());
			buffered.resetBuffer();
			buffered.setStatus(422);
			buffered.setContentType("text/html;charset=UTF-8");
			StringBuilder target = new StringBuilder("heating?preset=24h");
			for (String key : new String[]{"source", "selection", "sensor"}) {
				String value = request.getParameter(key);
				if (value != null && value.length() <= 128) {
					target.append("&amp;").append(key).append('=').append(java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8));
				}
			}
			buffered.getWriter().write("<!doctype html><html lang=\"nl\"><meta charset=\"utf-8\"><title>Analyse te groot</title>"
					+ "<main><h1>Kies een kortere periode</h1><p>Er zijn te veel gegevens voor dit overzicht. "
					+ "We tonen geen gedeeltelijke resultaten.</p><a href=\"" + target + "\">Probeer de laatste 24 uur</a></main></html>");
		}
		buffered.copyBodyToResponse();
	}
}
