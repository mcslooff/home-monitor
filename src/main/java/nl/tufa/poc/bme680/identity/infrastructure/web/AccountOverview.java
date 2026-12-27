package nl.tufa.poc.bme680.identity.infrastructure.web;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.security.BrowserResponses;

/** Per-navigation list filters only. No return URL, account summary, nonce or shared tab/session state. */
public record AccountOverview(Section section, String contextPath, String q, String facet, String status) {
	@Getter
	@RequiredArgsConstructor
	public enum Section {
		HTTP("/admin/ui/users", "role", Set.of("USER", "ADMIN", "SENSOR"),
				Set.of("created", "roles", "password", "enabled", "deleted", "recovered")),
		MQTT("/admin/ui/mqtt-identities", "kind", Set.of("DEVICE", "SERVICE"),
				Set.of("created", "rotated", "enabled", "granted", "revoked", "deleted"));

		private final String root;
		private final String facetKey;
		private final Set<String> facets;
		private final Set<String> results;
	}

	public AccountOverview {
		if (section == null || contextPath == null || q == null || q.length() > 64
				|| q.codePoints().anyMatch(Character::isISOControl) || facet == null
				|| !facet.isEmpty() && !section.facets.contains(facet)
				|| status == null || !Set.of("", "enabled", "disabled").contains(status)) {
			throw new IllegalArgumentException("Invalid overview filters");
		}
	}

	public static AccountOverview from(HttpServletRequest request, Section section) {
		var empty = new AccountOverview(section, request.getContextPath(), "", "", "");
		try {
			if ("GET".equals(request.getMethod()) && BrowserResponses.path(request).equals(section.root)) {
				for (String key : Set.of("q", section.facetKey, "status")) {
					if (request.getParameterValues(key) != null && request.getParameterValues(key).length != 1) {
						return empty;
					}
				}
				return new AccountOverview(section, request.getContextPath(), parameter(request, "q"),
						parameter(request, section.facetKey), parameter(request, "status"));
			}
			String[] values = request.getParameterValues("overview");
			if (values == null || values.length != 1 || values[0].isEmpty() || values[0].length() > 1024) {
				return empty;
			}
			var filters = new LinkedHashMap<String, String>();
			for (String pair : values[0].split("&", -1)) {
				String[] parts = pair.split("=", 2);
				if (parts.length != 2) {
					return empty;
				}
				String key = decode(parts[0]);
				if (!Set.of("q", section.facetKey, "status").contains(key) || filters.containsKey(key)) {
					return empty;
				}
				filters.put(key, decode(parts[1]));
			}
			return new AccountOverview(section, request.getContextPath(), filters.getOrDefault("q", ""),
					filters.getOrDefault(section.facetKey, ""), filters.getOrDefault("status", ""));
		} catch (IllegalArgumentException invalid) {
			return empty;
		}
	}

	public boolean active() {
		return !q.isEmpty() || !facet.isEmpty() || !status.isEmpty();
	}

	public String token() {
		var values = new LinkedHashMap<String, String>();
		values.put("q", q);
		values.put(section.facetKey, facet);
		values.put("status", status);
		return values.entrySet().stream().filter(entry -> !entry.getValue().isEmpty())
				.map(entry -> entry.getKey() + "=" + encode(entry.getValue())).collect(java.util.stream.Collectors.joining("&"));
	}

	public String listPath() {
		return section.root + (active() ? "?" + token() : "");
	}

	public String list() {
		return contextPath + listPath();
	}

	public String link(String suffix) {
		String allowed = section == Section.HTTP ? "new|[1-9][0-9]{0,18}(/(roles|password|enabled|delete|credential-recovery))?"
				: "new-device|new-service|[1-9][0-9]{0,18}(/(rotate|delete))?";
		if (!suffix.matches("/(" + allowed + ")")) {
			throw new IllegalArgumentException("Invalid overview navigation");
		}
		return contextPath + section.root + suffix + (active() ? "?overview=" + encode(token()) : "");
	}

	public String successPath(String result) {
		if (!section.results.contains(result)) {
			throw new IllegalArgumentException("Invalid overview result");
		}
		return listPath() + (active() ? "&" : "?") + "result=" + result;
	}

	public String success(String result) {
		return contextPath + successPath(result);
	}

	public String afterSuccess(String path) {
		if (active()) {
			var uri = URI.create(path);
			if ((uri.getPath().equals(section.root) || uri.getPath().matches(java.util.regex.Pattern.quote(section.root) + "/[1-9][0-9]{0,18}"))
					&& uri.getRawQuery() != null && uri.getRawQuery().startsWith("result=")
					&& section.results.contains(uri.getRawQuery().substring("result=".length()))) {
				return successPath(uri.getRawQuery().substring("result=".length()));
			}
		}
		return path;
	}

	public String loginNext() {
		return active() ? "&next=" + encode(listPath()) : "";
	}

	private static String parameter(HttpServletRequest request, String name) {
		String value = request.getParameter(name);
		return value == null ? "" : value;
	}

	private static String encode(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8);
	}

	private static String decode(String value) {
		return URLDecoder.decode(value, StandardCharsets.UTF_8);
	}
}
