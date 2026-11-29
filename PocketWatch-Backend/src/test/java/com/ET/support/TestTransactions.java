package com.ET.support;

import com.ET.transaction.entity.Transaction;
import com.ET.transaction.entity.TransactionSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** Small factory for persisted-style Transaction fixtures used by DB-backed tests. */
public final class TestTransactions {

    private TestTransactions() {
    }

    public static Transaction tx(Long userId, Long bankAccountId, LocalDate date, String description,
                                 String amount, Transaction.TransactionType type,
                                 Long categoryId, String merchantName, TransactionSource source) {
        Transaction t = Transaction.builder()
                .userId(userId)
                .bankAccountId(bankAccountId)
                .transactionDate(date)
                .description(description)
                .amount(new BigDecimal(amount))
                .type(type)
                .categoryId(categoryId)
                .merchantName(merchantName)
                .source(source)
                .isRecurring(false)
                .build();
        // Auditing fills these too; set explicitly so fixtures never depend on it.
        t.setCreatedAt(LocalDateTime.now());
        t.setUpdatedAt(LocalDateTime.now());
        return t;
    }

    public static Transaction debit(Long userId, Long accountId, LocalDate date, String description, String amount) {
        return tx(userId, accountId, date, description, amount, Transaction.TransactionType.DEBIT,
                null, null, TransactionSource.IMPORTED);
    }

    public static Transaction credit(Long userId, Long accountId, LocalDate date, String description, String amount) {
        return tx(userId, accountId, date, description, amount, Transaction.TransactionType.CREDIT,
                null, null, TransactionSource.IMPORTED);
    }
}
