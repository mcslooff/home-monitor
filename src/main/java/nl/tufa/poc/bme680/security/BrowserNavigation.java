package nl.tufa.poc.bme680.security;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;

import jakarta.servlet.http.HttpServletRequest;

/** Bounded, read-only browser destinations; never save requests, credentials or form bodies. */
public final class BrowserNavigation {
	private static final Set<String> HISTORY_FILTERS = Set.of("metric", "range", "from", "to", "period", "cursor", "preset");

	private BrowserNavigation() {
	}

	public static boolean signedIn(Authentication authentication) {
		return authentication != null && authentication.isAuthenticated()
				&& !(authentication instanceof AnonymousAuthenticationToken);
	}

	public static boolean hasRole(Authentication authentication, String role) {
		return signedIn(authentication) && authentication.getAuthorities().stream()
				.anyMatch(authority -> authority.getAuthority().equals("ROLE_" + role));
	}

	public static String landing(Authentication authentication, String requested) {
		String safe = safeTarget(requested);
		if (!safe.isEmpty() && (safe.startsWith("/dashboard") && hasRole(authentication, "USER")
				|| safe.startsWith("/admin/ui") && hasRole(authentication, "ADMIN")
				|| safe.equals("/account/passkeys") && (hasRole(authentication, "USER") || hasRole(authentication, "ADMIN")))) {
			return safe;
		}
		return hasRole(authentication, "USER") ? "/dashboard"
				: hasRole(authentication, "ADMIN") ? "/admin/ui" : "/login";
	}

	public static String loginTarget(HttpServletRequest request) {
		String explicit = safeTarget(request.getParameter("next"));
		if (!explicit.isEmpty()) {
			return explicit;
		}
		return switch (BrowserResponses.path(request)) {
			case "/admin/ui/login" -> "/admin/ui";
			case "/dashboard/login" -> "/dashboard";
			default -> "";
		};
	}

	public static String requestTarget(HttpServletRequest request) {
		if (!"GET".equals(request.getMethod())) {
			return "";
		}
		String path = BrowserResponses.path(request);
		if (path.equals("/login")) {
			return safeTarget(request.getParameter("next"));
		}
		return safeTarget(path + (request.getQueryString() == null ? "" : "?" + request.getQueryString()));
	}

	public static String loginUrl(HttpServletRequest request, String target) {
		String safe = safeTarget(target);
		return request.getContextPath() + "/login"
				+ (safe.isEmpty() ? "" : "?next=" + URLEncoder.encode(safe, StandardCharsets.UTF_8));
	}

	public static String safeTarget(String target) {
		if (target == null || target.isEmpty() || target.length() > 2048) {
			return "";
		}
		try {
			var uri = URI.create(target);
			String path = uri.getRawPath();
			if (uri.isAbsolute() || uri.getRawAuthority() != null || uri.getRawFragment() != null || path == null) {
				return "";
			}
			Set<String> filters = filters(path);
			if (filters == null) {
				return "";
			}
			if (uri.getRawQuery() != null) {
				var keys = new HashSet<String>();
				for (String pair : uri.getRawQuery().split("&", -1)) {
					String[] parts = pair.split("=", 2);
					String key = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
					String value = parts.length == 2 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "";
					if (!filters.contains(key) || !keys.add(key) || value.length() > 1024
							|| value.chars().anyMatch(character -> character < 32 || character == 127)) {
						return "";
					}
				}
			}
			return uri.toASCIIString();
		} catch (IllegalArgumentException failure) {
			return "";
		}
	}

	private static Set<String> filters(String path) {
		if (path.equals("/account/passkeys")) {
			return Set.of();
		}
		if (path.equals("/dashboard/sensors/history")) {
			return Set.of();
		}
		if (path.equals("/dashboard") || path.equals("/dashboard/")) {
			return Set.of("after");
		}
		if (path.equals("/dashboard/weather") || path.equals("/dashboard/weather/")) {
			return Set.of();
		}
		if (path.equals("/dashboard/weather/history")) {
			return Set.of("metric", "range", "from", "to", "preset");
		}
		if (path.equals("/dashboard/heating")) {
			return Set.of("source", "selection", "sensor", "from", "to", "fromOffset", "toOffset", "preset");
		}
		if (path.equals("/dashboard/remeha") || path.equals("/dashboard/remeha/")
				|| path.matches("/dashboard/remeha/[A-Za-z0-9_-]{1,684}")) {
			return Set.of();
		}
		if (path.matches("/dashboard/remeha/[A-Za-z0-9_-]{1,684}/history")) {
			return Set.of("metric", "zone", "selection", "range", "from", "to", "fromOffset", "toOffset", "before");
		}
		if (path.matches("/dashboard/remeha/[A-Za-z0-9_-]{1,684}/energy")) {
			return Set.of("granularity", "series", "range", "from", "to", "fromOffset", "toOffset", "after");
		}
		if (path.matches("/dashboard/sources/[A-Za-z0-9_-]{1,64}")) {
			return Set.of();
		}
		if (path.matches("/dashboard/sources/[A-Za-z0-9_-]{1,64}/(history|periods)")) {
			return HISTORY_FILTERS;
		}
		if (path.equals("/admin/ui") || path.equals("/admin/ui/") || path.equals("/admin/ui/passkeys")) {
			return Set.of();
		}
		if (path.equals("/admin/ui/users")) {
			return Set.of("q", "role", "status", "result");
		}
		if (path.equals("/admin/ui/mqtt-identities")) {
			return Set.of("q", "kind", "status", "result");
		}
		if (path.equals("/admin/ui/remeha")) {
			return Set.of("result");
		}
		if (path.matches("/admin/ui/(users|mqtt-identities)/[1-9][0-9]{0,18}")) {
			return Set.of("result", "overview");
		}
		if (path.matches("/admin/ui/users/(new|[1-9][0-9]{0,18}/(roles|password|enabled|delete))")
				|| path.matches("/admin/ui/mqtt-identities/(new-device|new-service|[1-9][0-9]{0,18}/(rotate|delete))")) {
			return Set.of("overview");
		}
		return null;
	}
}
