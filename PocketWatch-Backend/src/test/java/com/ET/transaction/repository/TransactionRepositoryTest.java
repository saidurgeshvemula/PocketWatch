package com.ET.transaction.repository;

import com.ET.transaction.entity.Transaction;
import com.ET.transaction.entity.TransactionSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static com.ET.support.TestTransactions.credit;
import static com.ET.support.TestTransactions.debit;
import static com.ET.support.TestTransactions.tx;
import static org.assertj.core.api.Assertions.assertThat;

// application.yml pins MySQLDialect via spring.jpa.properties; the embedded H2 used by
// @DataJpaTest is not in MySQL mode, so "engine=InnoDB" DDL fails unless we override it here.
@DataJpaTest(properties = "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect")
@ActiveProfiles("test")
class TransactionRepositoryTest {

    private static final Long USER = 1L;
    private static final Long OTHER_USER = 2L;
    private static final PageRequest PAGE = PageRequest.of(0, 50, Sort.by("transactionDate"));

    @Autowired private TransactionRepository repository;
    @Autowired private TestEntityManager em;

    private Long persist(Transaction t) {
        return em.persistAndFlush(t).getId();
    }

    private List<String> descriptions(Page<Transaction> page) {
        return page.getContent().stream().map(Transaction::getDescription).toList();
    }

    @Test
    void shouldFilterByUserDateTypeAccountSourceAndSearch() {
        persist(debit(USER, 10L, LocalDate.of(2024, 3, 5), "UPI SWIGGY ORDER", "450.00"));
        persist(credit(USER, 10L, LocalDate.of(2024, 3, 6), "SALARY", "50000.00"));
        persist(debit(USER, 11L, LocalDate.of(2024, 3, 7), "AMAZON", "999.00"));
        persist(debit(USER, 10L, LocalDate.of(2024, 4, 1), "APRIL SWIGGY", "300.00"));
        persist(tx(USER, null, LocalDate.of(2024, 3, 8), "AUTO FARE", "80.00",
                Transaction.TransactionType.DEBIT, 3L, null, TransactionSource.CASH));
        persist(debit(OTHER_USER, 20L, LocalDate.of(2024, 3, 5), "OTHER USER SWIGGY", "700.00"));

        LocalDate start = LocalDate.of(2024, 3, 1);
        LocalDate end = LocalDate.of(2024, 3, 31);

        assertThat(descriptions(repository.findWithFilters(USER, null, null, null, null, null, null, null, PAGE)))
                .hasSize(5).doesNotContain("OTHER USER SWIGGY");
        assertThat(descriptions(repository.findWithFilters(USER, start, end, null, null, null, null, null, PAGE)))
                .containsExactly("UPI SWIGGY ORDER", "SALARY", "AMAZON", "AUTO FARE");
        assertThat(descriptions(repository.findWithFilters(USER, start, end, null,
                Transaction.TransactionType.CREDIT, null, null, null, PAGE)))
                .containsExactly("SALARY");
        assertThat(descriptions(repository.findWithFilters(USER, null, null, null, null, null, 11L, null, PAGE)))
                .containsExactly("AMAZON");
        assertThat(descriptions(repository.findWithFilters(USER, null, null, null, null,
                TransactionSource.CASH, null, null, PAGE)))
                .containsExactly("AUTO FARE");
        assertThat(descriptions(repository.findWithFilters(USER, null, null, 3L, null, null, null, null, PAGE)))
                .containsExactly("AUTO FARE");
        assertThat(descriptions(repository.findWithFilters(USER, null, null, null, null, null, null, "swiggy", PAGE)))
                .containsExactly("UPI SWIGGY ORDER", "APRIL SWIGGY");
    }

    @Test
    void shouldDeleteOnlySelectedTransactionsOwnedByUser() {
        Long own1 = persist(debit(USER, 10L, LocalDate.of(2024, 3, 5), "A", "1.00"));
        Long own2 = persist(debit(USER, 10L, LocalDate.of(2024, 3, 6), "B", "2.00"));
        Long own3 = persist(debit(USER, 10L, LocalDate.of(2024, 3, 7), "C", "3.00"));
        Long foreign = persist(debit(OTHER_USER, 20L, LocalDate.of(2024, 3, 5), "X", "9.00"));

        int deleted = repository.deleteSelected(USER, List.of(own1, own2, foreign));
        em.clear();

        assertThat(deleted).isEqualTo(2);
        assertThat(repository.findById(foreign)).isPresent();
        assertThat(repository.findById(own3)).isPresent();
        assertThat(repository.findById(own1)).isEmpty();
    }

    @Test
    void shouldDeleteDateRangeInclusivelyForUserOnly() {
        persist(debit(USER, 10L, LocalDate.of(2024, 2, 29), "before", "1.00"));
        persist(debit(USER, 10L, LocalDate.of(2024, 3, 1), "first day", "1.00"));
        persist(debit(USER, 10L, LocalDate.of(2024, 3, 31), "last day", "1.00"));
        persist(debit(USER, 10L, LocalDate.of(2024, 4, 1), "after", "1.00"));
        persist(debit(OTHER_USER, 20L, LocalDate.of(2024, 3, 15), "other user", "1.00"));

        int deleted = repository.deleteByDateRange(USER, LocalDate.of(2024, 3, 1), LocalDate.of(2024, 3, 31));
        em.clear();

        assertThat(deleted).isEqualTo(2);
        assertThat(repository.findAll()).extracting(Transaction::getDescription)
                .containsExactlyInAnyOrder("before", "after", "other user");
    }

    @Test
    void shouldCountExactDuplicatesUsedForImportDeduplication() {
        LocalDate date = LocalDate.of(2024, 3, 5);
        persist(debit(USER, 10L, date, "NETFLIX", "649.00"));
        persist(debit(USER, 10L, date, "NETFLIX", "649.00"));
        persist(debit(OTHER_USER, 20L, date, "NETFLIX", "649.00"));

        assertThat(repository.countByUserIdAndTransactionDateAndDescriptionAndAmountAndType(
                USER, date, "NETFLIX", new BigDecimal("649.00"), Transaction.TransactionType.DEBIT)).isEqualTo(2L);
        assertThat(repository.countByUserIdAndTransactionDateAndDescriptionAndAmountAndType(
                USER, date, "NETFLIX", new BigDecimal("649.00"), Transaction.TransactionType.CREDIT)).isZero();
    }

    @Test
    void shouldFindTransactionOnlyForOwner() {
        Long id = persist(debit(USER, 10L, LocalDate.of(2024, 3, 5), "A", "1.00"));

        assertThat(repository.findByIdAndUserId(id, USER)).isPresent();
        assertThat(repository.findByIdAndUserId(id, OTHER_USER)).isEmpty();
    }
}
