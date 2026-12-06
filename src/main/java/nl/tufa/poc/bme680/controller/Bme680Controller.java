package nl.tufa.poc.bme680.controller;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.ExceptionHandler;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import nl.tufa.poc.bme680.controller.dto.Bme680MeasurementDto;
import nl.tufa.poc.bme680.services.Bme680Service;
import nl.tufa.poc.bme680.measurement.application.InvalidMeasurementTimeException;
import nl.tufa.poc.bme680.measurement.application.InvalidMeasurementException;
import nl.tufa.poc.bme680.measurement.domain.port.MeasurementRepository.StoreResult;
import nl.tufa.poc.bme680.measurement.application.MeasurementStorageException;

@Slf4j
@RestController
@RequiredArgsConstructor
public class Bme680Controller {

	private final Bme680Service bme680Service;
	
	@PostMapping(value = "/bme680", consumes = "application/json")
	public ResponseEntity<String> receiveMeasurement(@RequestBody @Valid Bme680MeasurementDto value,
			BindingResult bindingResult) {

		if (bindingResult.hasErrors()) {
			List<FieldError> errors = bindingResult.getFieldErrors();
			List<String> message = new ArrayList<>();
			for (FieldError e : errors) {
				message.add(e.getField());
			}
			
			String errorMessage = message.stream().collect(Collectors.joining(","));
			log.error("Field validation errors: {}", errorMessage);
			return ResponseEntity.badRequest().body(errorMessage);
		}

		if (bme680Service.registerMeasurement(value) == StoreResult.CONFLICT) {
			return ResponseEntity.status(409).body("measurement conflicts with stored values");
		}
		return ResponseEntity.ok("success");
	}

	@ExceptionHandler(InvalidMeasurementTimeException.class)
	public ResponseEntity<String> invalidMeasurementTime(InvalidMeasurementTimeException exception) {
		return ResponseEntity.badRequest().body(exception.getMessage());
	}

	@ExceptionHandler(InvalidMeasurementException.class)
	public ResponseEntity<String> invalidMeasurement(InvalidMeasurementException exception) {
		return ResponseEntity.badRequest().body(exception.getMessage());
	}

	@ExceptionHandler(MeasurementStorageException.class)
	public ResponseEntity<String> storageFailed(MeasurementStorageException exception) {
		return ResponseEntity.status(503).body("measurement storage unavailable; replay may be required");
	}

}
