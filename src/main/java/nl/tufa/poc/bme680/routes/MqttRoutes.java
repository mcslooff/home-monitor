package nl.tufa.poc.bme680.routes;

import java.nio.charset.StandardCharsets;

import org.apache.camel.LoggingLevel;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.model.dataformat.JsonLibrary;
import org.springframework.context.annotation.DependsOn;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;
import nl.tufa.poc.bme680.identity.application.MqttAuthorizationService;
import nl.tufa.poc.bme680.measurement.application.InvalidMeasurementTimeException;
import nl.tufa.poc.bme680.measurement.application.InvalidMeasurementException;
import nl.tufa.poc.bme680.measurement.application.MeasurementStorageException;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import nl.tufa.poc.bme680.controller.dto.Bme680MeasurementDto;
import nl.tufa.poc.bme680.services.Bme680Service;

@Slf4j
@Component
@DependsOn({ "mqttBroker" })
@RequiredArgsConstructor
public class MqttRoutes extends RouteBuilder {
	
	private final Bme680Service bme680Service;
	@Value("${mqtt.consumer.topics}")
	private String subscriptionTopics;
	@Value("${mqtt.consumer.enabled}")
	private boolean consumerEnabled;
	@Value("${mqtt.producer.enabled}")
	private boolean producerEnabled;
	@Value("${mqtt.producer.topic}")
	private String producerTopic;
	@Value("${mqtt.client-id}")
	private String clientId;
	@Value("${camel.component.paho.user-name:}")
	private String username;
	@Value("${camel.component.paho.password:}")
	private String password;
	
    @Override
    public void configure() {
        var topics = MqttMeasurementSource.topics(subscriptionTopics);
        MqttMeasurementSource.requireCredentials(consumerEnabled || producerEnabled, username, password, clientId);
        if (producerEnabled && !MqttAuthorizationService.isMeasurementTopic(producerTopic)) {
            throw new IllegalArgumentException("mqtt.producer.topic must be one concrete measurement topic");
        }

        // Subscribe separately to each configured exact topic, using distinct SERVICE connection IDs.
        for (int index = 0; index < topics.size(); index++) {
            String topic = topics.get(index);
            String suffix = index == 0 ? "" : "-" + (index + 1);
            from("paho:" + topic
                + "?clientId={{mqtt.client-id}}:consumer" + suffix
                + "&qos=1"
                + "&cleanSession=true")
            .routeId("mqtt-consumer" + suffix)
            .autoStartup("{{mqtt.consumer.enabled}}")
            .startupOrder(index + 1)
            .doTry()
            .setProperty("measurementTopic", header("CamelMqttTopic"))
            .unmarshal()
                .json(JsonLibrary.Jackson, Bme680MeasurementDto.class)
            .process(exchange -> {
                var measurement = MqttMeasurementSource.bind(topic,
                        exchange.getProperty("measurementTopic", String.class),
                        exchange.getMessage().getBody(Bme680MeasurementDto.class));
                bme680Service.registerMqttMeasurement(measurement);
            })
            .doCatch(InvalidMeasurementTimeException.class, InvalidMeasurementException.class,
                    tools.jackson.core.JacksonException.class, IllegalArgumentException.class)
                .log(LoggingLevel.WARN, "MQTT measurement outcome=rejected")
            .doCatch(MeasurementStorageException.class)
                .log(LoggingLevel.WARN, "MQTT measurement outcome=storage_failed; pre-commit loss is possible")
            .doCatch(Exception.class)
                .log(LoggingLevel.WARN, "MQTT measurement outcome=storage_failed; processing failed before confirmed storage")
            .end();
        }

        // Producer: reusable route for publishing a JSON string.
        from("direct:publishMeasurement")
            .routeId("mqtt-producer")
            .autoStartup("{{mqtt.producer.enabled}}")
            .startupOrder(topics.size() + 1)
            .process(exchange -> {
                String json = exchange.getMessage().getBody(String.class);
                exchange.getMessage().setBody(
                    json.getBytes(StandardCharsets.UTF_8)
                );
            })
            .to("paho:{{mqtt.producer.topic}}"
                + "?clientId={{mqtt.client-id}}:producer"
                + "&qos=1"
                + "&cleanSession=true"
                + "&lazyStartProducer=" + !producerEnabled
                + "&retained=false")
            .log("Published MQTT measurement");

        // Demo: generate a measurement every five seconds.
//        from("timer:measurement?delay=2000&period=5000")
//            .routeId("demo-measurement")
//            .startupOrder(3)
//            .process(exchange -> {
//                String json = """
//                    {
//                      "deviceId": "demo-sensor",
//                      "timestamp": "%s",
//                      "temperature": 21.5,
//                      "humidity": 62.0
//                    }
//                    """.formatted(Instant.now());
//
//                exchange.getMessage().setBody(json);
//            })
//            .to("direct:publishMeasurement");
    }
}
