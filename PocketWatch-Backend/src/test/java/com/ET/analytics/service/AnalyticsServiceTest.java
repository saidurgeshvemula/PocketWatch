package com.ET.analytics.service;

import com.ET.analytics.dto.CategoryBreakdown;
import com.ET.analytics.dto.MerchantSummary;
import com.ET.analytics.dto.MonthlySummary;
import com.ET.analytics.repository.AnalyticsRepository;
import com.ET.category.entity.Category;
import com.ET.category.repository.CategoryRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AnalyticsServiceTest {

    private static final Long USER = 1L;
    private static final LocalDate START = LocalDate.of(2024, 3, 1);
    private static final LocalDate END = LocalDate.of(2024, 3, 31);

    @Mock private AnalyticsRepository analyticsRepository;
    @Mock private CategoryRepository categoryRepository;

    @InjectMocks
    private AnalyticsService service;

    private static List<Object[]> rows(Object[]... rows) {
        List<Object[]> list = new ArrayList<>();
        for (Object[] row : rows) {
            list.add(row);
        }
        return list;
    }

    @Test
    void shouldReturnMonthlyIncomeExpensesAndSavings() {
        when(analyticsRepository.sumIncome(USER, START, END, null)).thenReturn(new BigDecimal("50000.00"));
        when(analyticsRepository.sumExpenses(USER, START, END, null)).thenReturn(new BigDecimal("32000.50"));
        when(analyticsRepository.countTransactions(USER, START, END, null)).thenReturn(12L);

        MonthlySummary summary = service.getSummary(USER, START, END, null);

        assertThat(summary.month()).isEqualTo("2024-03");
        assertThat(summary.totalIncome()).isEqualByComparingTo("50000.00");
        assertThat(summary.totalExpenses()).isEqualByComparingTo("32000.50");
        assertThat(summary.netSavings()).isEqualByComparingTo("17999.50");
        assertThat(summary.transactionCount()).isEqualTo(12L);
    }

    @Test
    void shouldReportNegativeSavingsForAccountSpecificOverspend() {
        when(analyticsRepository.sumIncome(USER, START, END, 7L)).thenReturn(new BigDecimal("1000.00"));
        when(analyticsRepository.sumExpenses(USER, START, END, 7L)).thenReturn(new BigDecimal("1500.00"));
        when(analyticsRepository.countTransactions(USER, START, END, 7L)).thenReturn(3L);

        assertThat(service.getSummary(USER, START, END, 7L).netSavings()).isEqualByComparingTo("-500.00");
    }

    @Test
    void shouldReturnCategoryBreakdownWithPercentagesAndNames() {
        when(analyticsRepository.sumByCategory(USER, START, END, null)).thenReturn(rows(
                new Object[]{2L, new BigDecimal("750.00"), 3L},
                new Object[]{42L, new BigDecimal("250.00"), 1L}));
        when(categoryRepository.findAll()).thenReturn(List.of(
                Category.builder().id(2L).name("Food & Dining").build()));

        List<CategoryBreakdown> result = service.getByCategory(USER, START, END, null);

        assertThat(result).hasSize(2);
        assertThat(result.get(0).categoryName()).isEqualTo("Food & Dining");
        assertThat(result.get(0).percentage()).isEqualTo(75.0);
        assertThat(result.get(0).transactionCount()).isEqualTo(3L);
        assertThat(result.get(1).categoryName()).isEqualTo("Unknown");
        assertThat(result.get(1).percentage()).isEqualTo(25.0);
    }

    @Test
    void shouldReturnZeroPercentagesWhenTotalIsZero() {
        when(analyticsRepository.sumByCategory(USER, START, END, null)).thenReturn(rows(
                new Object[]{2L, BigDecimal.ZERO, 1L}));
        when(categoryRepository.findAll()).thenReturn(List.of());

        assertThat(service.getByCategory(USER, START, END, null).get(0).percentage()).isZero();
    }

    @Test
    void shouldLimitTopMerchantsToTen() {
        List<Object[]> merchantRows = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            merchantRows.add(new Object[]{"Merchant " + i, new BigDecimal(1000 - i), 1L});
        }
        when(analyticsRepository.topMerchants(USER, START, END, null)).thenReturn(merchantRows);

        List<MerchantSummary> result = service.getTopMerchants(USER, START, END, null);

        assertThat(result).hasSize(10);
        assertThat(result.get(0).merchantName()).isEqualTo("Merchant 0");
    }

    @Test
    void shouldMapMonthlyBreakdownRowsIncludingNetSavings() {
        when(analyticsRepository.monthlyBreakdown(org.mockito.ArgumentMatchers.eq(USER),
                org.mockito.ArgumentMatchers.any(LocalDate.class),
                org.mockito.ArgumentMatchers.isNull()))
                .thenReturn(rows(
                        new Object[]{"2024-01", new BigDecimal("1000.00"), new BigDecimal("400.00"), 5L},
                        new Object[]{"2024-02", new BigDecimal("0.00"), new BigDecimal("250.00"), 2L}));

        List<MonthlySummary> result = service.getMonthly(USER, null);

        assertThat(result).extracting(MonthlySummary::month).containsExactly("2024-01", "2024-02");
        assertThat(result.get(0).netSavings()).isEqualByComparingTo("600.00");
        assertThat(result.get(1).netSavings()).isEqualByComparingTo("-250.00");
        assertThat(result.get(0).transactionCount()).isEqualTo(5L);
    }
}
