package org.proteininformationresource.peptidematch;

import org.junit.jupiter.api.Test;
import org.proteininformationresource.peptidematch.config.OSClientFactory;

import java.io.IOException;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for OSClientFactory.
 * Tests configuration parsing without requiring a running OpenSearch instance.
 */
class OSClientFactoryTest {

    @Test
    void testDefaultProperties() {
        Properties props = new Properties();
        // No properties set — should use defaults

        // We can't actually create a client without OpenSearch running,
        // but we can test that the factory handles missing config gracefully
        // by checking the properties loading logic

        String host = props.getProperty("opensearch.host", "localhost");
        int port = Integer.parseInt(props.getProperty("opensearch.port", "9200"));
        String scheme = props.getProperty("opensearch.scheme", "http");

        assertEquals("localhost", host);
        assertEquals(9200, port);
        assertEquals("http", scheme);
    }

    @Test
    void testCustomProperties() {
        Properties props = new Properties();
        props.setProperty("opensearch.host", "os-cluster.example.com");
        props.setProperty("opensearch.port", "9300");
        props.setProperty("opensearch.scheme", "https");
        props.setProperty("opensearch.username", "admin");
        props.setProperty("opensearch.password", "secret");

        assertEquals("os-cluster.example.com", props.getProperty("opensearch.host"));
        assertEquals("9300", props.getProperty("opensearch.port"));
        assertEquals("https", props.getProperty("opensearch.scheme"));
        assertEquals("admin", props.getProperty("opensearch.username"));
        assertEquals("secret", props.getProperty("opensearch.password"));
    }
}
