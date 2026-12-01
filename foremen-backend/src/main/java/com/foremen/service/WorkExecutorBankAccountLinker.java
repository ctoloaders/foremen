package com.foremen.service;

import com.foremen.dao.BankAccountDao;
import com.foremen.dao.WorkExecutorDao;
import com.foremen.dao.model.BankAccountEntity;
import com.foremen.dao.model.WorkExecutorBankAccountEntity;
import com.foremen.dao.model.WorkExecutorEntity;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * FOR-05-14 R1.9, R1.10: links a work executor bank account to a bank-integration account
 * ({@link BankAccountEntity}) when the normalized numbers are equal. Normalization removes all whitespace
 * and the leading country prefix (for example {@code PL}). The first matching integration account (lowest
 * id) wins; no match leaves the link empty. Runs on executor account save and on every change of the
 * integration accounts (create, number change, synchronization).
 */
@Component
public class WorkExecutorBankAccountLinker {

    private static final Pattern WHITESPACE = Pattern.compile("[\\s\\u00A0]+");
    private static final Pattern COUNTRY_PREFIX = Pattern.compile("^[A-Z]{2}");

    private final BankAccountDao bankAccountDao;
    private final WorkExecutorDao executorDao;

    public WorkExecutorBankAccountLinker(BankAccountDao bankAccountDao, WorkExecutorDao executorDao) {
        this.bankAccountDao = bankAccountDao;
        this.executorDao = executorDao;
    }

    /** Removes whitespace and the leading two-letter country prefix; {@code null} when nothing is left. */
    public static String normalize(String number) {
        if (number == null) {
            return null;
        }
        String value = WHITESPACE.matcher(number).replaceAll("").toUpperCase(Locale.ROOT);
        value = COUNTRY_PREFIX.matcher(value).replaceFirst("");
        return value.isEmpty() ? null : value;
    }

    /** Recomputes the link of every account of one executor. */
    @Transactional
    public void relink(WorkExecutorEntity executor) {
        apply(List.of(executor), index());
    }

    /** Recomputes the link of every account of every executor. */
    @Transactional
    public void relinkAll() {
        apply(executorDao.findAll(), index());
    }

    private Map<String, Long> index() {
        Map<String, Long> byNumber = new HashMap<>();
        for (BankAccountEntity account : bankAccountDao.findBankAccountsWithNumber()) {
            putIfAbsent(byNumber, normalize(account.getIban()), account.getId());
            putIfAbsent(byNumber, normalize(account.getAccountNumber()), account.getId());
        }
        return byNumber;
    }

    private static void putIfAbsent(Map<String, Long> map, String key, Long id) {
        if (key != null) {
            map.putIfAbsent(key, id);
        }
    }

    private static void apply(Iterable<WorkExecutorEntity> executors, Map<String, Long> index) {
        for (WorkExecutorEntity executor : executors) {
            for (WorkExecutorBankAccountEntity account : executor.getBankAccounts()) {
                String key = normalize(account.getAccountNumber());
                Long target = key == null ? null : index.get(key);
                if (!Objects.equals(account.getBankAccountId(), target)) {
                    account.setBankAccountId(target);
                }
            }
        }
    }
}
