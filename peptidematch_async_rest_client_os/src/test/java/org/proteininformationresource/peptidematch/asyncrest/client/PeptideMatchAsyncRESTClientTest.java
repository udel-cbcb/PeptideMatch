package org.proteininformationresource.peptidematch.asyncrest.client;

import static org.junit.jupiter.api.Assertions.*;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

public class PeptideMatchAsyncRESTClientTest {

    @Test
    public void testDefaultConstructor() {
        PeptideMatchAsyncRESTClient client = new PeptideMatchAsyncRESTClient();
        assertNotNull(client);
    }

    @Test
    public void testParameterizedConstructor() {
        String serviceUrl = "http://localhost:8080/peptidematchwses/asyncrest/";
        PeptideMatchAsyncRESTClient client = new PeptideMatchAsyncRESTClient(serviceUrl);
        assertNotNull(client);
    }

    @Test
    public void testServiceUrlValidation() {
        String validUrl = "https://research.bioinformatics.udel.edu/peptidematchwses/asyncrest/";
        PeptideMatchAsyncRESTClient client = new PeptideMatchAsyncRESTClient(validUrl);
        assertNotNull(client);
    }

    @Test
    public void testLocalhostUrl() {
        String localhostUrl = "http://localhost:8080/peptidematchwses/asyncrest/";
        PeptideMatchAsyncRESTClient client = new PeptideMatchAsyncRESTClient(localhostUrl);
        assertNotNull(client);
    }

    /** Starts a tiny server that records the POSTed form body and answers 202 + Location. */
    private static String postedForm(boolean useFourArgOverload, boolean spOnly) throws Exception {
        AtomicReference<String> body = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/asyncrest/", exchange -> {
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String location = "http://localhost:" + server.getAddress().getPort() + "/asyncrest/jobs/PM20260101abc";
            exchange.getResponseHeaders().add("Location", location);
            exchange.sendResponseHeaders(202, -1);
            exchange.close();
        });
        server.start();
        try {
            PeptideMatchAsyncRESTClient client =
                new PeptideMatchAsyncRESTClient("http://localhost:" + server.getAddress().getPort() + "/asyncrest/");
            if (useFourArgOverload) {
                client.submitJob("VWLRRCT", "9606", "on", spOnly);
            } else {
                client.submitJob("VWLRRCT", "9606", "on");
            }
            client.close();
        } finally {
            server.stop(0);
        }
        return body.get();
    }

    @Test
    public void testSpOnlySentAsProductionParameter() throws Exception {
        String form = postedForm(true, true);
        assertTrue(form.contains("spOnly=on"), form);
        assertTrue(form.contains("peps=VWLRRCT"), form);
        assertTrue(form.contains("taxIds=9606"), form);
        assertTrue(form.contains("lEQi=on"), form);
    }

    @Test
    public void testSpOnlyNotSentWhenFalseOrOmitted() throws Exception {
        assertFalse(postedForm(true, false).contains("spOnly"));
        assertFalse(postedForm(false, false).contains("spOnly"));
    }
}
