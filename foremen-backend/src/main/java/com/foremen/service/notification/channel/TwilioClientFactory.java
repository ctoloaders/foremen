package com.foremen.service.notification.channel;

import org.apache.http.client.config.RequestConfig;
import org.springframework.stereotype.Component;

import com.twilio.http.NetworkHttpClient;
import com.twilio.http.TwilioRestClient;

/**
 * FOR-05-07c (Requirements 9.4, 9.5, 9.6): shared Twilio REST client with connect/read timeouts.
 * Created lazily from the configured credentials, which are never logged.
 */
@Component
public class TwilioClientFactory {

    static final int CONNECT_TIMEOUT_MS = 5_000;
    static final int READ_TIMEOUT_MS = 10_000;

    private final NotificationChannelsProperties properties;
    private volatile TwilioRestClient client;

    public TwilioClientFactory(NotificationChannelsProperties properties) {
        this.properties = properties;
    }

    public TwilioRestClient client() {
        TwilioRestClient local = client;
        if (local == null) {
            synchronized (this) {
                local = client;
                if (local == null) {
                    RequestConfig config = RequestConfig.custom()
                            .setConnectTimeout(CONNECT_TIMEOUT_MS)
                            .setConnectionRequestTimeout(CONNECT_TIMEOUT_MS)
                            .setSocketTimeout(READ_TIMEOUT_MS)
                            .build();
                    NotificationChannelsProperties.Twilio twilio = properties.twilio();
                    local = new TwilioRestClient.Builder(twilio.accountSid(), twilio.authToken())
                            .httpClient(new NetworkHttpClient(config))
                            .build();
                    client = local;
                }
            }
        }
        return local;
    }
}
