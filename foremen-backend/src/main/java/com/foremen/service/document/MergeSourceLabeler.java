package com.foremen.service.document;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

import com.foremen.dao.model.UserEntity;
import com.foremen.dao.model.WorkExecutorEntity;
import com.foremen.service.signing.merge.MergeContext;

/**
 * FOR-05-08 Round 11 item 3: says where each merge token value comes from. Pure: the kind follows
 * the token prefix, the label names the person or entity the value was read from.
 */
final class MergeSourceLabeler {

    static final String CLIENT = "CLIENT";
    static final String REPRESENTATIVE = "REPRESENTATIVE";
    static final String PROJECT = "PROJECT";
    static final String COMPANY = "COMPANY";
    static final String OFFER = "OFFER";

    private MergeSourceLabeler() {
    }

    static Map<String, DocumentMergePreviewDto.Source> sources(Collection<String> tokenKeys, MergeContext ctx) {
        Map<String, DocumentMergePreviewDto.Source> out = new LinkedHashMap<>();
        for (String key : tokenKeys) {
            if (key == null) {
                continue;
            }
            out.put(key, sourceOf(key, ctx));
        }
        return out;
    }

    static DocumentMergePreviewDto.Source sourceOf(String key, MergeContext ctx) {
        if (key.startsWith("client.")) {
            UserEntity client = ctx.primaryClient();
            String name = client == null ? null : client.getName();
            if ("client.address".equals(key)) {
                String own = ctx.clientProfile() == null ? null : ctx.clientProfile().getAddress();
                if (own == null || own.isBlank()) {
                    // The client address falls back to the project address.
                    return new DocumentMergePreviewDto.Source(
                            PROJECT, ctx.project() == null ? null : ctx.project().getName());
                }
            }
            return new DocumentMergePreviewDto.Source(CLIENT, name);
        }
        if (key.startsWith("executor.representative")) {
            UserEntity rep = ctx.representative();
            return new DocumentMergePreviewDto.Source(REPRESENTATIVE, rep == null ? null : rep.getName());
        }
        if (key.startsWith("executor.")) {
            WorkExecutorEntity executor = ctx.workExecutor();
            String label = executor == null ? null
                    : (executor.getDisplayName() != null ? executor.getDisplayName() : executor.getLegalName());
            if (label == null && ctx.companyProfile() != null) {
                label = ctx.companyProfile().getFullName();
            }
            return new DocumentMergePreviewDto.Source(COMPANY, label);
        }
        if (key.startsWith("offer.")) {
            return new DocumentMergePreviewDto.Source(OFFER, null);
        }
        return new DocumentMergePreviewDto.Source(
                PROJECT, ctx.project() == null ? null : ctx.project().getName());
    }
}
