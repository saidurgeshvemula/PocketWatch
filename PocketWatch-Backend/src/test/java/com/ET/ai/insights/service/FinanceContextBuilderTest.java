package com.ET.ai.insights.service;

import com.ET.analytics.dto.CategoryBreakdown;
import com.ET.analytics.dto.MerchantSummary;
import com.ET.analytics.dto.MonthlySummary;
import com.ET.analytics.service.AnalyticsService;
import com.ET.transaction.entity.BankAccount;
import com.ET.transaction.repository.BankAccountRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FinanceContextBuilderTest {

    private static final Long USER = 1L;
    private static final LocalDate START = LocalDate.of(2024, 3, 1);
    private static final LocalDate END = LocalDate.of(2024, 3, 31);

    @Mock private AnalyticsService analyticsService;
    @Mock private BankAccountRepository bankAccountRepository;

    @InjectMocks
    private FinanceContextBuilder builder;

    private static MonthlySummary summary() {
        return new MonthlySummary("2024-03", new BigDecimal("50000.00"), new BigDecimal("12000.00"),
                new BigDecimal("38000.00"), 25);
    }

    private void stubSelectedMonth(Long accountId, List<CategoryBreakdown> categories) {
        when(analyticsService.getSummary(USER, START, END, accountId)).thenReturn(summary());
        when(analyticsService.getByCategory(USER, START, END, accountId)).thenReturn(categories);
        when(analyticsService.getTopMerchants(USER, START, END, accountId)).thenReturn(List.of(
                new MerchantSummary("Swiggy", new BigDecimal("2400.00"), 6)));
        when(analyticsService.getCashIncome(USER, START, END)).thenReturn(new BigDecimal("0.00"));
        when(analyticsService.getCashExpenses(USER, START, END)).thenReturn(new BigDecimal("300.00"));
        when(analyticsService.getCashTransactionCount(USER, START, END)).thenReturn(2L);
    }

    @Test
    void shouldBuildContextForSelectedMonthAndAccount() {
        stubSelectedMonth(7L, List.of(
                new CategoryBreakdown(2L, "Food & Dining", new BigDecimal("750.00"), 3, 75.0)));

        String context = builder.buildContext(USER, YearMonth.of(2024, 3), 7L);

        assertThat(context)
                .contains("Selected Month: 2024-03")
                .contains("Selected Bank Account ID: 7")
                .contains("Total Income: ₹50000.00")
                .contains("Total Expenses: ₹12000.00")
                .contains("Net Savings: ₹38000.00")
                .contains("Food & Dining: ₹750.00")
                .contains("Swiggy: ₹2400.00")
                .contains("Cash Expenses: ₹300.00")
                .contains("Cash Net: ₹-300.00")
                .contains("Cash Transactions: 2");
    }

    @Test
    void shouldLabelAllAccountsWhenNoAccountSelectedAndLimitCategoriesToFive() {
        List<CategoryBreakdown> categories = new ArrayList<>();
        for (int i = 1; i <= 7; i++) {
            categories.add(new CategoryBreakdown((long) i, "Category" + i, new BigDecimal("10.00"), 1, 10.0));
        }
        stubSelectedMonth(null, categories);

        String context = builder.buildContext(USER, YearMonth.of(2024, 3), null);

        assertThat(context).contains("Selected Bank Account ID: ALL ACCOUNTS")
                .contains("Category5")
                .doesNotContain("Category6");
    }

    @Test
    void shouldBuildChatContextWithAccountsAndSixMonthTrend() {
        when(analyticsService.getSummary(eq(USER), any(), any(), isNull())).thenReturn(summary());
        when(analyticsService.getByCategory(eq(USER), any(), any(), isNull())).thenReturn(List.of());
        when(analyticsService.getTopMerchants(eq(USER), any(), any(), isNull())).thenReturn(List.of());
        when(analyticsService.getCashIncome(eq(USER), any(), any())).thenReturn(BigDecimal.ZERO);
        when(analyticsService.getCashExpenses(eq(USER), any(), any())).thenReturn(BigDecimal.ZERO);
        when(analyticsService.getCashTransactionCount(eq(USER), any(), any())).thenReturn(0L);
        List<MonthlySummary> trend = new ArrayList<>();
        for (int m = 1; m <= 8; m++) {
            trend.add(new MonthlySummary(String.format("2024-%02d", m), BigDecimal.ONE, BigDecimal.ONE,
                    BigDecimal.ZERO, 1));
        }
        when(analyticsService.getMonthly(USER, null)).thenReturn(trend);
        when(bankAccountRepository.findByUserIdOrderByCreatedAtDesc(USER)).thenReturn(List.of(
                BankAccount.builder().id(7L).userId(USER).nickname("Salary").bankName("HDFC")
                        .accountType(BankAccount.AccountType.SAVINGS).build()));

        String context = builder.buildChatContext(USER, null);

        assertThat(context)
                .contains("Scope: ALL ACCOUNTS COMBINED")
                .contains("[id 7] Salary (HDFC)")
                .contains("2024-06")
                .doesNotContain("2024-07");
    }
}
