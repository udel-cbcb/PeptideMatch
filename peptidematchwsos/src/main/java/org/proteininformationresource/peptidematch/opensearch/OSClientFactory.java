package org.proteininformationresource.peptidematch.opensearch;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

import org.apache.hc.client5.http.auth.AuthScope;
import org.apache.hc.client5.http.auth.UsernamePasswordCredentials;
import org.apache.hc.client5.http.impl.auth.BasicCredentialsProvider;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.util.Timeout;
import org.opensearch.client.json.jackson.JacksonJsonpMapper;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.transport.OpenSearchTransport;
import org.opensearch.client.transport.httpclient5.ApacheHttpClient5TransportBuilder;

/**
 * Factory for OpenSearch clients. Reads opensearch.properties from the classpath
 * (opensearch.host/port/scheme/username/password); defaults to http://localhost:9200.
 */
public class OSClientFactory {

    public static OpenSearchClient createClient() throws IOException {
        return createClient(loadProperties());
    }

    public static OpenSearchClient createClient(Properties props) throws IOException {
        String host = props.getProperty("opensearch.host", "localhost");
        int port = Integer.parseInt(props.getProperty("opensearch.port", "9200"));
        String scheme = props.getProperty("opensearch.scheme", "http");
        String username = props.getProperty("opensearch.username", "");
        String password = props.getProperty("opensearch.password", "");

        ApacheHttpClient5TransportBuilder builder =
                ApacheHttpClient5TransportBuilder.builder(new HttpHost(scheme, host, port));
        builder.setMapper(new JacksonJsonpMapper());

        builder.setHttpClientConfigCallback(b -> {
            b.setDefaultRequestConfig(RequestConfig.custom()
                    .setConnectTimeout(Timeout.ofSeconds(30))
                    .setResponseTimeout(Timeout.ofMinutes(10))
                    .setConnectionRequestTimeout(Timeout.ofSeconds(30))
                    .build());
            if (!username.isEmpty() && !password.isEmpty()) {
                BasicCredentialsProvider creds = new BasicCredentialsProvider();
                creds.setCredentials(new AuthScope(new HttpHost(scheme, host, port)),
                        new UsernamePasswordCredentials(username, password.toCharArray()));
                b.setDefaultCredentialsProvider(creds);
            }
            return b;
        });

        OpenSearchTransport transport = builder.build();
        return new OpenSearchClient(transport);
    }

    private static Properties loadProperties() {
        Properties props = new Properties();
        try (InputStream is = OSClientFactory.class.getClassLoader().getResourceAsStream("opensearch.properties")) {
            if (is != null) {
                props.load(is);
            }
        } catch (IOException e) {
            // use defaults
        }
        return props;
    }
}
