package nl.tufa.poc.bme680.security;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.view.RedirectView;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import nl.tufa.poc.bme680.identity.infrastructure.web.PasskeyLoginSettings;

@Controller
@RequiredArgsConstructor
public class BrowserLoginController {
	private final PasskeyLoginSettings passkeys;

	@GetMapping("/login")
	public Object login(@RequestParam(required = false) String next, Authentication authentication, Model model,
			HttpServletRequest request) {
		String destination = BrowserNavigation.landing(authentication, next);
		boolean noWebAccess = BrowserNavigation.signedIn(authentication) && destination.equals("/login");
		if (BrowserNavigation.signedIn(authentication) && !noWebAccess) {
			return redirect(request.getContextPath() + destination);
		}
		model.addAttribute("next", BrowserNavigation.safeTarget(next));
		model.addAttribute("noWebAccess", noWebAccess);
		model.addAttribute("loginUsername", BrowserLoginFeedback.takeUsername(request));
		model.addAttribute("passkeyLoginEnabled", passkeys.enabled());
		model.addAttribute("passkeyLoginSecure", passkeys.secure(request));
		model.addAttribute("passkeyOrigin", passkeys.origin());
		return "browser/login";
	}

	@GetMapping({"/admin/ui/login", "/dashboard/login"})
	public RedirectView legacyLogin(HttpServletRequest request) {
		String url = BrowserNavigation.loginUrl(request, BrowserNavigation.loginTarget(request));
		for (String notice : new String[]{"error", "accountChanged", "reauthenticate"}) {
			if (request.getParameterMap().containsKey(notice)) {
				url += (url.contains("?") ? "&" : "?") + notice;
			}
		}
		return redirect(url);
	}

	private RedirectView redirect(String url) {
		var view = new RedirectView(url, false);
		view.setExposeModelAttributes(false);
		return view;
	}
}
