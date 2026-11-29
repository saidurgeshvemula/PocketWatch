package com.ET.analytics.repository;

import com.ET.transaction.entity.Transaction;
import com.ET.transaction.entity.TransactionSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static com.ET.support.TestTransactions.credit;
import static com.ET.support.TestTransactions.tx;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the custom JPQL aggregation queries against a real (H2) database.
 * monthlyBreakdown() is deliberately NOT tested here: it groups by EXTRACT(...)
 * while selecting a CONCAT over the same expressions, which MySQL accepts but
 * H2 rejects ("must be in the GROUP BY list"). Its row mapping is unit-tested in
 * AnalyticsServiceTest; the query itself needs a MySQL (Testcontainers) test.
 */
// application.yml pins MySQLDialect via spring.jpa.properties; the embedded H2 used by
// @DataJpaTest is not in MySQL mode, so "engine=InnoDB" DDL fails unless we override it here.
@DataJpaTest(properties = "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect")
@ActiveProfiles("test")
class AnalyticsRepositoryTest {

    private static final Long USER = 1L;
    private static final Long OTHER_USER = 2L;
    private static final Long ACCOUNT_A = 10L;
    private static final Long ACCOUNT_B = 11L;
    private static final Long FOOD = 2L;
    private static final Long SHOPPING = 3L;
    private static final LocalDate START = LocalDate.of(2024, 3, 1);
    private static final LocalDate END = LocalDate.of(2024, 3, 31);

    @Autowired private AnalyticsRepository repository;
    @Autowired private TestEntityManager em;

    private static Transaction debit(Long user, Long account, LocalDate date, String amount,
                                     Long category, String merchant, TransactionSource source) {
        return tx(user, account, date, "desc", amount, Transaction.TransactionType.DEBIT, category, merchant, source);
    }

    @BeforeEach
    void seed() {
        TransactionSource imported = TransactionSource.IMPORTED;
        // User 1 - March 2024
        em.persist(credit(USER, ACCOUNT_A, LocalDate.of(2024, 3, 1), "Salary", "50000.00"));
        em.persist(debit(USER, ACCOUNT_A, LocalDate.of(2024, 3, 5), "1200.00", FOOD, "Swiggy", imported));
        em.persist(debit(USER, ACCOUNT_A, LocalDate.of(2024, 3, 10), "800.00", FOOD, "Swiggy", imported));
        em.persist(debit(USER, ACCOUNT_B, LocalDate.of(2024, 3, 15), "3000.00", SHOPPING, "Amazon", imported));
        em.persist(debit(USER, ACCOUNT_A, LocalDate.of(2024, 3, 20), "200.00", null, null, imported));
        em.persist(debit(USER, null, LocalDate.of(2024, 3, 31), "500.00", FOOD, null, TransactionSource.CASH));
        // User 1 - outside the range
        em.persist(debit(USER, ACCOUNT_A, LocalDate.of(2024, 4, 1), "999.00", FOOD, "Swiggy", imported));
        em.persist(credit(USER, ACCOUNT_A, LocalDate.of(2024, 2, 29), "Refund", "100.00"));
        // User 2 - same month, must never leak into user 1's numbers
        em.persist(debit(OTHER_USER, 20L, LocalDate.of(2024, 3, 5), "7777.00", FOOD, "Swiggy", imported));
        em.persist(credit(OTHER_USER, 20L, LocalDate.of(2024, 3, 6), "Salary", "9999.00"));
        em.flush();
    }

    @Test
    void shouldReturnMonthlyIncomeAndExpensesForUserWithInclusiveDateBounds() {
        assertThat(repository.sumIncome(USER, START, END, null)).isEqualByComparingTo("50000.00");
        assertThat(repository.sumExpenses(USER, START, END, null)).isEqualByComparingTo("5700.00");
        assertThat(repository.countTransactions(USER, START, END, null)).isEqualTo(6L);
    }

    @Test
    void shouldRestrictTotalsToSelectedBankAccount() {
        assertThat(repository.sumIncome(USER, START, END, ACCOUNT_A)).isEqualByComparingTo("50000.00");
        assertThat(repository.sumExpenses(USER, START, END, ACCOUNT_A)).isEqualByComparingTo("2200.00");
        assertThat(repository.countTransactions(USER, START, END, ACCOUNT_A)).isEqualTo(4L);
        assertThat(repository.sumIncome(USER, START, END, ACCOUNT_B)).isEqualByComparingTo("0");
    }

    @Test
    void shouldReturnZeroForUserWithoutTransactions() {
        assertThat(repository.sumIncome(99L, START, END, null)).isEqualByComparingTo("0");
        assertThat(repository.sumExpenses(99L, START, END, null)).isEqualByComparingTo("0");
        assertThat(repository.countTransactions(99L, START, END, null)).isZero();
    }

    @Test
    void shouldGroupExpensesByCategoryOrderedByAmountExcludingUncategorized() {
        List<Object[]> rows = repository.sumByCategory(USER, START, END, null);

        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)[0]).isEqualTo(SHOPPING);
        assertThat((BigDecimal) rows.get(0)[1]).isEqualByComparingTo("3000.00");
        assertThat(rows.get(0)[2]).isEqualTo(1L);
        assertThat(rows.get(1)[0]).isEqualTo(FOOD);
        assertThat((BigDecimal) rows.get(1)[1]).isEqualByComparingTo("2500.00");
        assertThat(rows.get(1)[2]).isEqualTo(3L);
    }

    @Test
    void shouldReturnTopMerchantsForUserOnly() {
        List<Object[]> rows = repository.topMerchants(USER, START, END, null);

        assertThat(rows).extracting(r -> r[0]).containsExactly("Amazon", "Swiggy");
        assertThat((BigDecimal) rows.get(1)[1]).isEqualByComparingTo("2000.00");
        assertThat(rows.get(1)[2]).isEqualTo(2L);
    }

    @Test
    void shouldSumCashTransactionsSeparately() {
        assertThat(repository.sumCashExpenses(USER, START, END)).isEqualByComparingTo("500.00");
        assertThat(repository.sumCashIncome(USER, START, END)).isEqualByComparingTo("0");
        assertThat(repository.countCashTransactions(USER, START, END)).isEqualTo(1L);
        assertThat(repository.countCashTransactions(OTHER_USER, START, END)).isZero();
    }
}
