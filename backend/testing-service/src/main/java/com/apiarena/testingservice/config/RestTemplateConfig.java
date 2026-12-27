package com.apiarena.testingservice.config;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

@Configuration
public class RestTemplateConfig {

    /**
     * Never follows redirects: a redirect is an answer to grade, not a place to go.
     *
     * <p>The JDK client also supports PATCH, which HttpURLConnection rejects.
     */
    @Bean
    public RestTemplate restTemplate() {
        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(8))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(25));
        RestTemplate restTemplate = new RestTemplate(factory);
        restTemplate.getInterceptors().add((request, body, execution) -> new BoundedResponse(execution.execute(request, body)));
        return restTemplate;
    }

    /** Submissions are untrusted: an endless body would take the whole heap of this service. */
    static final int MAX_BODY_BYTES = 5 * 1024 * 1024;

    private static final class BoundedResponse implements ClientHttpResponse {

        private final ClientHttpResponse response;
        private final byte[] body;

        BoundedResponse(ClientHttpResponse response) throws IOException {
            this.response = response;
            InputStream in = response.getBody();
            this.body = in.readNBytes(MAX_BODY_BYTES + 1);
            if (body.length > MAX_BODY_BYTES) {
                in.close(); // before response.close(), which would first read the rest
                response.close();
                throw new IOException("Response body over " + MAX_BODY_BYTES + " bytes");
            }
        }

        @Override
        public InputStream getBody() {
            return new ByteArrayInputStream(body);
        }

        @Override
        public HttpStatusCode getStatusCode() throws IOException {
            return response.getStatusCode();
        }

        @Override
        public String getStatusText() throws IOException {
            return response.getStatusText();
        }

        @Override
        public HttpHeaders getHeaders() {
            return response.getHeaders();
        }

        @Override
        public void close() {
            response.close();
        }
    }
}
