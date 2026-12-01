package com.foremen.service.signing.merge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.foremen.dao.model.ClientProfileEntity;
import com.foremen.dao.model.ClientType;
import com.foremen.dao.model.SignableDocumentEntity;
import com.foremen.dao.model.UserEntity;

/** FOR-05-14 R2.5: {@code client.*} tokens read the client profile first and fall back to the user row. */
class ClientProfileResolverTest {

    private final ClientResolver resolver = new ClientResolver();

    private static UserEntity user() {
        UserEntity user = new UserEntity();
        user.setName("Jan Kowalski");
        user.setEmail("login@example.com");
        user.setPhone("+48 500 100 200");
        return user;
    }

    private static MergeContext ctx(ClientProfileEntity profile) {
        return MergeContext.builder()
                .document(new SignableDocumentEntity())
                .clientMembers(List.of(user()))
                .clientProfile(profile)
                .build();
    }

    @Test
    void profileValuesWinOverUserRow() {
        ClientProfileEntity profile = new ClientProfileEntity();
        profile.setClientType(ClientType.COMPANY);
        profile.setName("Acme Sp. z o.o.");
        profile.setNip("5260250995");
        profile.setAddress("ul. Klienta 1, Warszawa");
        profile.setPhone("+48 111 222 333");
        profile.setDocumentEmail("docs@acme.pl");
        MergeContext ctx = ctx(profile);

        assertThat(resolver.resolve(ClientResolver.TOKEN_CONTACT_NAME, ctx)).isEqualTo("Acme Sp. z o.o.");
        assertThat(resolver.resolve(ClientResolver.TOKEN_CONTACT_EMAIL, ctx)).isEqualTo("docs@acme.pl");
        assertThat(resolver.resolve(ClientResolver.TOKEN_CONTACT_ADDRESS, ctx)).isEqualTo("ul. Klienta 1, Warszawa");
        assertThat(resolver.resolve(ClientResolver.TOKEN_PHONE, ctx)).isEqualTo("+48 111 222 333");
        assertThat(resolver.resolve(ClientResolver.TOKEN_NIP, ctx)).isEqualTo("5260250995");
    }

    @Test
    void blankProfileFallsBackToUserRowAndNipStaysMissingForPerson() {
        ClientProfileEntity profile = new ClientProfileEntity();
        profile.setNip("5260250995");
        MergeContext ctx = ctx(profile);

        assertThat(resolver.resolve(ClientResolver.TOKEN_CONTACT_NAME, ctx)).isEqualTo("Jan Kowalski");
        assertThat(resolver.resolve(ClientResolver.TOKEN_CONTACT_EMAIL, ctx)).isEqualTo("login@example.com");
        assertThat(resolver.resolve(ClientResolver.TOKEN_PHONE, ctx)).isEqualTo("+48 500 100 200");
        assertThat(resolver.resolve(ClientResolver.TOKEN_NIP, ctx)).isNull();
    }
}
