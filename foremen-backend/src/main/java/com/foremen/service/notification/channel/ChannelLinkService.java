package com.foremen.service.notification.channel;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.foremen.dao.NotificationLinkTokenDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.UserNotificationChannelDao;
import com.foremen.dao.model.NotificationChannel;
import com.foremen.dao.model.NotificationLinkTokenEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.dao.model.UserNotificationChannelEntity;
import com.foremen.exception.ForemenApiException;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;

/**
 * FOR-05-07c (Requirements 5, 6, 13.2): the Telegram / WhatsApp linking handshake.
 *
 * <p>Tokens are generated from {@link SecureRandom}, stored only as a SHA-256 hex hash, valid for
 * {@value #TOKEN_TTL_MINUTES} minutes, single-use, and rate-limited per user and channel. An address
 * (chat id / number) belongs to one user at a time: linking it again re-binds it and switches the
 * previous owner's channel off.
 */
@Service
@RequiredArgsConstructor
public class ChannelLinkService {

    static final String TOO_MANY = "error.notificationChannel.tooManyLinkRequests";
    static final String UNAVAILABLE = "error.notificationChannel.unavailable";
    static final String UNKNOWN_CHANNEL = "error.notificationChannel.unknownChannel";

    static final int TOKEN_TTL_MINUTES = 15;
    static final int MAX_TOKENS_PER_HOUR = 10;
    /** Unambiguous alphabet (no 0/O, 1/I/L). */
    static final String CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    static final int CODE_LENGTH = 8;

    private static final Logger log = LoggerFactory.getLogger(ChannelLinkService.class);
    private static final String WHATSAPP_PREFIX = "whatsapp:";
    private static final Pattern LINK_MESSAGE = Pattern.compile("^\\s*LINK\\s+([A-Za-z0-9]{4,16})\\s*$",
            Pattern.CASE_INSENSITIVE);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final NotificationLinkTokenDao tokenDao;
    private final UserNotificationChannelDao channelDao;
    private final UserDao userDao;
    private final NotificationChannelsProperties properties;
    private final EntityManager entityManager;

    /** Response of {@code POST /api/notification-channels/{channel}/link-token}. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record IssuedLink(String deepLink, String code, String whatsappNumber, LocalDateTime expiresAt) {
    }

    /** Result of the Telegram handshake: {@code LINKED} with the user's locale, or {@code INVALID}. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TelegramLinkResult(String status, String locale) {
        static TelegramLinkResult invalid() {
            return new TelegramLinkResult("INVALID", null);
        }
    }

    /** Outcome of an inbound WhatsApp message. */
    public enum WhatsAppOutcome { LINKED, INVALID_CODE, HELP }

    public record WhatsAppLinkResult(WhatsAppOutcome outcome, Locale locale) {
    }

    /** Issues a link token for TELEGRAM or WHATSAPP; invalidates earlier unused ones (Requirement 5.2). */
    @Transactional
    public IssuedLink issue(Long actingUserId, NotificationChannel channel) {
        if (channel != NotificationChannel.TELEGRAM && channel != NotificationChannel.WHATSAPP) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, UNKNOWN_CHANNEL);
        }
        UserEntity user = userDao.findById(actingUserId)
                .orElseThrow(() -> new ForemenApiException(HttpStatus.NOT_FOUND, "error.entity.not.found", actingUserId));
        String whatsappNumber = null;
        if (channel == NotificationChannel.TELEGRAM) {
            if (!properties.telegram().configured() || properties.telegram().botUsername().isBlank()) {
                throw new ForemenApiException(HttpStatus.CONFLICT, UNAVAILABLE);
            }
        } else {
            whatsappNumber = digitsOf(properties.twilio().whatsappFrom());
            if (!properties.twilio().whatsappConfigured() || whatsappNumber.isEmpty()) {
                throw new ForemenApiException(HttpStatus.CONFLICT, UNAVAILABLE);
            }
        }
        LocalDateTime now = LocalDateTime.now();
        long issued = tokenDao.countByUserIdAndChannelAndCreatedAtAfter(actingUserId, channel, now.minusHours(1));
        if (issued >= MAX_TOKENS_PER_HOUR) {
            throw new ForemenApiException(HttpStatus.TOO_MANY_REQUESTS, TOO_MANY)
                    .withHeader("Retry-After", "3600");
        }
        for (NotificationLinkTokenEntity previous
                : tokenDao.findByUserIdAndChannelAndUsedAtIsNull(actingUserId, channel)) {
            previous.setUsedAt(now);
        }

        String secret = channel == NotificationChannel.TELEGRAM ? newTelegramToken() : newWhatsAppCode();
        NotificationLinkTokenEntity token = new NotificationLinkTokenEntity();
        token.setUser(user);
        token.setChannel(channel);
        token.setTokenHash(sha256Hex(secret));
        token.setCreatedAt(now);
        token.setExpiresAt(now.plusMinutes(TOKEN_TTL_MINUTES));
        tokenDao.save(token);
        log.info("notification link token issued userId={} channel={}", actingUserId, channel);

        if (channel == NotificationChannel.TELEGRAM) {
            String deepLink = "https://t.me/" + properties.telegram().botUsername() + "?start=link_" + secret;
            return new IssuedLink(deepLink, null, null, token.getExpiresAt());
        }
        String deepLink = "https://wa.me/" + whatsappNumber + "?text=LINK%20" + secret;
        return new IssuedLink(deepLink, secret, "+" + whatsappNumber, token.getExpiresAt());
    }

    /** Bot handshake (Requirements 5.5-5.7). Never reveals why a token is invalid. */
    @Transactional
    public TelegramLinkResult consumeTelegram(String token, Long chatId) {
        if (token == null || token.isBlank() || chatId == null) {
            return TelegramLinkResult.invalid();
        }
        Optional<NotificationLinkTokenEntity> valid = findValid(token.trim(), NotificationChannel.TELEGRAM);
        if (valid.isEmpty()) {
            return TelegramLinkResult.invalid();
        }
        NotificationLinkTokenEntity entity = valid.get();
        entity.setUsedAt(LocalDateTime.now());
        tokenDao.save(entity);
        UserEntity user = entity.getUser();
        bind(user, NotificationChannel.TELEGRAM, String.valueOf(chatId));
        log.info("notification channel linked userId={} channel=TELEGRAM", user.getId());
        return new TelegramLinkResult("LINKED", localeOf(user).getLanguage());
    }

    /**
     * Inbound WhatsApp message (Requirement 6.4-6.6). {@code from} is Twilio's {@code whatsapp:+E164}.
     * Anything other than {@code LINK <code>} changes nothing and yields {@code HELP}.
     */
    @Transactional
    public WhatsAppLinkResult consumeWhatsApp(String messageBody, String from) {
        Matcher m = messageBody == null ? null : LINK_MESSAGE.matcher(messageBody);
        if (m == null || !m.matches()) {
            return new WhatsAppLinkResult(WhatsAppOutcome.HELP, null);
        }
        String address = normalizeWhatsAppAddress(from);
        if (address == null) {
            return new WhatsAppLinkResult(WhatsAppOutcome.INVALID_CODE, null);
        }
        Optional<NotificationLinkTokenEntity> valid = findValid(m.group(1).toUpperCase(Locale.ROOT),
                NotificationChannel.WHATSAPP);
        if (valid.isEmpty()) {
            return new WhatsAppLinkResult(WhatsAppOutcome.INVALID_CODE, null);
        }
        NotificationLinkTokenEntity entity = valid.get();
        entity.setUsedAt(LocalDateTime.now());
        tokenDao.save(entity);
        UserEntity user = entity.getUser();
        bind(user, NotificationChannel.WHATSAPP, address);
        log.info("notification channel linked userId={} channel=WHATSAPP", user.getId());
        return new WhatsAppLinkResult(WhatsAppOutcome.LINKED, localeOf(user));
    }

    /** Stores {@code address} for the user, re-binding it away from any other user (Requirement 5.7). */
    private void bind(UserEntity user, NotificationChannel channel, String address) {
        channelDao.findByChannelAndAddress(channel, address).ifPresent(other -> {
            if (!other.getUser().getId().equals(user.getId())) {
                other.setAddress(null);
                other.setLinkedAt((LocalDateTime) null);
                other.setEnabled(false);
                // flush so the partial unique (channel, address) index is free before the new row is written
                channelDao.save(other);
                entityManager.flush();
            }
        });
        UserNotificationChannelEntity row = channelDao.findByUserIdAndChannel(user.getId(), channel)
                .orElseGet(() -> {
                    UserNotificationChannelEntity created = new UserNotificationChannelEntity();
                    created.setUser(user);
                    created.setChannel(channel);
                    return created;
                });
        row.setAddress(address);
        row.setLinkedAt(LocalDateTime.now());
        row.setEnabled(true);
        channelDao.save(row);
    }

    private Optional<NotificationLinkTokenEntity> findValid(String secret, NotificationChannel channel) {
        String hash = sha256Hex(secret);
        return tokenDao.findByTokenHash(hash)
                .filter(t -> MessageDigest.isEqual(hash.getBytes(StandardCharsets.UTF_8),
                        t.getTokenHash().getBytes(StandardCharsets.UTF_8)))
                .filter(t -> t.getChannel() == channel)
                .filter(t -> t.getUsedAt() == null)
                .filter(t -> t.getExpiresAt().isAfter(LocalDateTime.now()));
    }

    private static String normalizeWhatsAppAddress(String from) {
        if (from == null) {
            return null;
        }
        String s = from.trim();
        if (s.regionMatches(true, 0, WHATSAPP_PREFIX, 0, WHATSAPP_PREFIX.length())) {
            s = s.substring(WHATSAPP_PREFIX.length());
        }
        s = s.trim();
        if (!s.startsWith("+")) {
            s = "+" + s;
        }
        return s.matches("^\\+[1-9]\\d{7,14}$") ? WHATSAPP_PREFIX + s : null;
    }

    private static Locale localeOf(UserEntity user) {
        Locale l = user.getLocale();
        return l == null ? Locale.of("ru") : l;
    }

    private static String digitsOf(String number) {
        return number == null ? "" : number.replaceAll("\\D", "");
    }

    static String newTelegramToken() {
        byte[] bytes = new byte[32]; // 256 bits
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String newWhatsAppCode() {
        StringBuilder sb = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            sb.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
        }
        return sb.toString();
    }

    static String sha256Hex(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
