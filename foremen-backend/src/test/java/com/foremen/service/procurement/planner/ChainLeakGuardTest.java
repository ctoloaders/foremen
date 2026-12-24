package com.foremen.service.procurement.planner;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.RegexPatternTypeFilter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.foremen.dao.model.SourcingPath;
import com.foremen.service.procurement.planner.BoardService.Card;
import com.foremen.service.procurement.planner.BoardService.Material;

/**
 * FOR-11-07 task 2.8 (R13.4, R15.2): {@link PositionChainDto} carries identifiers, numbers and statuses only,
 * is never referenced from a CLIENT DTO, and attaching it to the board card keeps the board contract
 * compatible (additive, nullable).
 *
 * <p>Repeatability: pure reflection and JSON, no state.
 *
 * <p>Validates Requirements 13.4, 15.2.
 */
class ChainLeakGuardTest {

    private static final Pattern MONEY_NAME = Pattern.compile(
            "(?i).*(price|amount|total|cost|margin|net|gross|vat|money|sum|paid|balance|iban|account).*");
    private static final Set<Class<?>> ALLOWED_TYPES = Set.of(Long.class, String.class, java.time.LocalDate.class,
            java.time.LocalDateTime.class, java.time.LocalTime.class, java.time.OffsetDateTime.class,
            // FOR-11-05 Round 6 #10: the open return flag (not money).
            boolean.class);

    @Test
    @DisplayName("PositionChainDto has no money field: Long ids, String numbers/statuses and date-time stamps")
    void chainHasNoMoneyField() {
        for (var component : PositionChainDto.class.getRecordComponents()) {
            assertThat(ALLOWED_TYPES).as("type of %s", component.getName()).contains(component.getType());
            assertThat(component.getType()).isNotEqualTo(BigDecimal.class);
            assertThat(MONEY_NAME.matcher(component.getName()).matches())
                    .as("component name %s looks like money", component.getName()).isFalse();
        }
    }

    @Test
    @DisplayName("no CLIENT DTO references PositionChainDto, directly or through generics")
    void clientDtosDoNotReferenceChain() throws Exception {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(
                    org.springframework.beans.factory.annotation.AnnotatedBeanDefinition beanDefinition) {
                return true;
            }
        };
        scanner.addIncludeFilter(new RegexPatternTypeFilter(Pattern.compile(".*")));

        List<String> offenders = new ArrayList<>();
        int inspected = 0;
        for (BeanDefinition definition : scanner.findCandidateComponents("com.foremen")) {
            String name = definition.getBeanClassName();
            String simple = name.substring(name.lastIndexOf('.') + 1);
            boolean clientDto = simple.matches(".*\\$?Client[A-Z].*") || simple.contains("ForClient")
                    || name.contains(".client.");
            if (!clientDto || name.equals(PositionChainDto.class.getName())) {
                continue;
            }
            Class<?> type;
            try {
                type = Class.forName(name, false, getClass().getClassLoader());
            } catch (Throwable unloadable) {
                continue;
            }
            inspected++;
            for (Field field : type.getDeclaredFields()) {
                if (references(field.getGenericType(), 0)) {
                    offenders.add(name + "#" + field.getName());
                }
            }
        }
        assertThat(inspected).as("CLIENT DTO classes inspected").isPositive();
        assertThat(offenders).as("CLIENT DTOs referencing PositionChainDto").isEmpty();
    }

    @Test
    @DisplayName("board contract: chain is the last component of the card; in the planner row chain is followed by roomName")
    void boardContractIsCompatible() throws Exception {
        List<String> card = names(Card.class);
        assertThat(card).startsWith("positionId", "projectId", "projectName", "material", "sellerName", "quantity",
                "unitName", "requestId", "requestReferenceNumber", "siteDeliveryDate", "late", "deliveryRisk",
                "orderByDate", "sourcingPath", "money", "clientUnpaid");
        assertThat(card.get(card.size() - 1)).isEqualTo("chain");
        assertThat(card).hasSize(17);
        List<String> row = names(PlannerRowDto.class);
        // FOR-11-07b R5 #23 appended the work / responsible fields after roomName; chain is still followed
        // directly by roomName.
        assertThat(row).contains("chain", "roomName");
        assertThat(row.indexOf("roomName")).isEqualTo(row.indexOf("chain") + 1);
        assertThat(BoardService.COLUMNS).hasSize(6);

        ObjectMapper json = new ObjectMapper().findAndRegisterModules();
        Card withoutChain = new Card(1L, 2L, "P", new Material("m", "p", null), "s", BigDecimal.ONE, "pcs", null,
                null, LocalDate.of(2026, 1, 1), false, false, null, SourcingPath.AGREED, null, false, null);
        JsonNode tree = json.valueToTree(withoutChain);
        assertThat(tree.has("chain")).isTrue();
        assertThat(tree.get("chain").isNull()).isTrue();

        // A payload written by an older producer (no "chain" key) still deserialises
        ((com.fasterxml.jackson.databind.node.ObjectNode) tree).remove("chain");
        assertThat(json.treeToValue(tree, Card.class).chain()).isNull();
    }

    private static List<String> names(Class<? extends Record> type) {
        return java.util.Arrays.stream(type.getRecordComponents()).map(c -> c.getName()).toList();
    }

    private static boolean references(Type type, int depth) {
        if (depth > 4) {
            return false;
        }
        if (type instanceof Class<?> c) {
            if (c == PositionChainDto.class) {
                return true;
            }
            if (c.isArray()) {
                return references(c.getComponentType(), depth + 1);
            }
            return false;
        }
        if (type instanceof ParameterizedType p) {
            for (Type arg : p.getActualTypeArguments()) {
                if (references(arg, depth + 1)) {
                    return true;
                }
            }
            return false;
        }
        if (type instanceof GenericArrayType g) {
            return references(g.getGenericComponentType(), depth + 1);
        }
        if (type instanceof WildcardType w) {
            for (Type bound : w.getUpperBounds()) {
                if (references(bound, depth + 1)) {
                    return true;
                }
            }
        }
        return false;
    }
}
