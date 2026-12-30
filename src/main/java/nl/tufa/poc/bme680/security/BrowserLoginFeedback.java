package nl.tufa.poc.bme680.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.util.WebUtils;

/** One-use display hint in the existing anonymous session, never a URL or account lookup. */
final class BrowserLoginFeedback {
	private static final String USERNAME = BrowserLoginFeedback.class.getName() + ".username";

	private BrowserLoginFeedback() { }

	static void rememberUsername(HttpServletRequest request) {
		clear(request);
		String value = request.getParameter("username");
		if (value != null) {
			value = value.trim();
			if (!value.isEmpty() && value.length() <= 64
					&& value.chars().noneMatch(character -> Character.isISOControl(character))) {
				request.getSession().setAttribute(USERNAME, value);
			}
		}
	}

	static String takeUsername(HttpServletRequest request) {
		var session = request.getSession(false);
		if (session == null) {
			return "";
		}
		synchronized (WebUtils.getSessionMutex(session)) {
			Object value = session.getAttribute(USERNAME);
			session.removeAttribute(USERNAME);
			return request.getParameterMap().containsKey("error") && value instanceof String name ? name : "";
		}
	}

	static void clear(HttpServletRequest request) {
		var session = request.getSession(false);
		if (session != null) {
			session.removeAttribute(USERNAME);
		}
	}
}
