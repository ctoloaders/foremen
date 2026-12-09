package com.foremen.service.messagetemplate;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.http.client.config.RequestConfig;
import org.springframework.stereotype.Component;

import com.foremen.service.notification.channel.NotificationChannelsProperties;
import com.twilio.http.NetworkHttpClient;
import com.twilio.http.TwilioRestClient;
import com.twilio.rest.content.v1.Content;
import com.twilio.rest.content.v1.content.ApprovalCreate;
import com.twilio.rest.content.v1.content.ApprovalFetch;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-07c (Requirement 18.2, 18.4): Twilio Java SDK implementation of {@link TwilioContentGateway}.
 * Uses a dedicated {@link TwilioRestClient} with explicit connect and read timeouts. Credentials come
 * only from {@link NotificationChannelsProperties} and are never logged.
 */
@Slf4j
@Component
public class TwilioContentSdkGateway implements TwilioContentGateway {

    private static final int TIMEOUT_MILLIS = 10_000;
    private static final String CATEGORY_UTILITY = "UTILITY";

    private final NotificationChannelsProperties properties;
    private final AtomicReference<TwilioRestClient> client = new AtomicReference<>();

    public TwilioContentSdkGateway(NotificationChannelsProperties properties) {
        this.properties = properties;
    }

    @Override
    public String createTextContent(String friendlyName, String language, String body,
                                    Map<String, String> sampleVariables) {
        Content.TwilioText text = new Content.TwilioText();
        text.setBody(body);
        Content.Types types = new Content.Types();
        types.setTwilioText(text);
        Content.ContentCreateRequest request = new Content.ContentCreateRequest(friendlyName, types);
        request.setLanguage(language);
        request.setVariables(sampleVariables);
        return Content.creator(request).create(restClient()).getSid();
    }

    @Override
    public void submitWhatsAppApproval(String contentSid, String approvalName) {
        ApprovalCreate.ContentApprovalRequest request =
                new ApprovalCreate.ContentApprovalRequest(approvalName, CATEGORY_UTILITY);
        ApprovalCreate.creator(contentSid, request).create(restClient());
    }

    @Override
    public ApprovalState fetchWhatsAppApproval(String contentSid) {
        ApprovalFetch fetched = ApprovalFetch.fetcher(contentSid).fetch(restClient());
        Map<String, Object> whatsapp = fetched.getWhatsapp();
        if (whatsapp == null) {
            return new ApprovalState("pending", null);
        }
        Object status = whatsapp.get("status");
        Object reason = whatsapp.get("rejection_reason");
        String reasonText = reason == null || String.valueOf(reason).isBlank() ? null : String.valueOf(reason);
        return new ApprovalState(status == null ? "pending" : String.valueOf(status).toLowerCase(), reasonText);
    }

    private TwilioRestClient restClient() {
        TwilioRestClient existing = client.get();
        if (existing != null) {
            return existing;
        }
        NotificationChannelsProperties.Twilio twilio = properties.twilio();
        RequestConfig config = RequestConfig.custom()
                .setConnectTimeout(TIMEOUT_MILLIS)
                .setConnectionRequestTimeout(TIMEOUT_MILLIS)
                .setSocketTimeout(TIMEOUT_MILLIS)
                .build();
        TwilioRestClient created = new TwilioRestClient.Builder(twilio.accountSid(), twilio.authToken())
                .httpClient(new NetworkHttpClient(config))
                .build();
        client.compareAndSet(null, created);
        return client.get();
    }
}
