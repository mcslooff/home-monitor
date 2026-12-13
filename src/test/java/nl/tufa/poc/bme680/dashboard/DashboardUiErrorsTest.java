package nl.tufa.poc.bme680.dashboard;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import nl.tufa.poc.bme680.dashboard.infrastructure.web.DashboardUiErrors;
import nl.tufa.poc.bme680.security.BrowserResponses;

class DashboardUiErrorsTest {
	@Test
	void testReadFailureHasNoSuccessfulRefreshOrStorageDiagnostics() throws Exception {
		var responses = mock(BrowserResponses.class);
		var request = new MockHttpServletRequest("GET", "/dashboard");
		var response = new MockHttpServletResponse();
		new DashboardUiErrors(responses).unavailable(request, response);
		verify(responses).error(request, response, 503, "Meetgegevens zijn tijdelijk niet beschikbaar. "
				+ "Er is geen geslaagde verversing. Probeer het later opnieuw.");
	}
}
