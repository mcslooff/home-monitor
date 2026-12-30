package nl.tufa.poc.bme680.security;

import java.io.IOException;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class BrowserResponses {
	private final TemplateEngine templates;

	public static boolean isFragment(HttpServletRequest request) {
		return "true".equalsIgnoreCase(request.getHeader("HX-Request"));
	}

	public static String path(HttpServletRequest request) {
		String path = request.getServletPath();
		return path.isEmpty() ? request.getRequestURI().substring(request.getContextPath().length()) : path;
	}

	public static String uiRoot(HttpServletRequest request) {
		String path = path(request);
		if (path.startsWith("/account/passkeys") || path.startsWith("/webauthn/")) {
			return request.isUserInRole("USER") ? "/dashboard" : "/admin/ui";
		}
		return path.equals("/dashboard") || path.startsWith("/dashboard/") ? "/dashboard" : "/admin/ui";
	}

	public void login(HttpServletRequest request, HttpServletResponse response) throws IOException {
		login(request, response, request.getRequestedSessionId() != null && !request.isRequestedSessionIdValid());
	}

	public void login(HttpServletRequest request, HttpServletResponse response, boolean reauthenticate) throws IOException {
		String login = BrowserNavigation.loginUrl(request, BrowserNavigation.requestTarget(request));
		if (reauthenticate) {
			login += (login.contains("?") ? "&" : "?") + "reauthenticate";
		}
		if (isFragment(request)) {
			response.setHeader("HX-Redirect", login);
			error(request, response, 401, "Meld je aan om verder te gaan.");
		} else {
			response.sendRedirect(login);
		}
	}

	public void error(HttpServletRequest request, HttpServletResponse response, int status, String message)
			throws IOException {
		response.setStatus(status);
		response.setContentType("text/html;charset=UTF-8");
		response.setHeader("Cache-Control", "no-store");
		response.setHeader("Vary", "HX-Request");
		var model = new Context(request.getLocale(), Map.of("status", status, "message", message,
				"uiPath", request.getContextPath() + uiRoot(request),
				"dashboard", uiRoot(request).equals("/dashboard")));
		templates.process(isFragment(request) ? "admin/fragments/error" : "admin/error", model, response.getWriter());
	}
}
