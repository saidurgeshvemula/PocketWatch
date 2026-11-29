package com.ET.categorization.engine;

import com.ET.analytics.service.AnalyticsService;
import com.ET.categorization.ai.AICategorizationStrategy;
import com.ET.categorization.dto.CategorizationResult;
import com.ET.categorization.dto.CategorizationSource;
import com.ET.categorization.dto.ExtractedMerchantInfo;
import com.ET.categorization.extraction.MerchantExtractor;
import com.ET.categorization.merchant.MerchantLookupService;
import com.ET.categorization.rules.RuleEngine;
import com.ET.category.entity.Category;
import com.ET.category.repository.CategoryRepository;
import com.ET.transaction.entity.Transaction;
import com.ET.transaction.repository.TransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CategorizationEngineTest {

    private static final Long USER = 1L;
    private static final String SWIGGY_UPI = "UPI/DR/412345678901/SWIGGY/YESB/swiggy@ybl";

    @Mock private MerchantLookupService merchantLookupService;
    @Mock private RuleEngine ruleEngine;
    @Mock private AICategorizationStrategy aiStrategy;
    @Mock private CategoryRepository categoryRepository;
    @Mock private TransactionRepository transactionRepository;
    @Mock private AnalyticsService analyticsService;

    @Captor
    private ArgumentCaptor<Map<Integer, ExtractedMerchantInfo>> aiBatchCaptor;

    private CategorizationEngine engine;

    @BeforeEach
    void setUp() {
        engine = new CategorizationEngine(new MerchantExtractor(), merchantLookupService, ruleEngine,
                aiStrategy, categoryRepository, transactionRepository, analyticsService);
        lenient().when(categoryRepository.findAll()).thenReturn(List.of(
                Category.builder().id(1L).name("Income").build(),
                Category.builder().id(2L).name("Food & Dining").build(),
                Category.builder().id(3L).name("Shopping").build(),
                Category.builder().id(99L).name("Other").build()));
    }

    private static Transaction tx(String description, Transaction.TransactionType type) {
        return Transaction.builder()
                .userId(USER).description(description).amount(new BigDecimal("100.00"))
                .transactionDate(LocalDate.of(2024, 3, 1)).type(type)
                .build();
    }

    private static CategorizationResult result(Long merchantId, Long categoryId, String name,
                                               CategorizationSource source, String merchantName) {
        return new CategorizationResult(merchantId, categoryId, name, 90, source, "reason", merchantName);
    }

    @Test
    void shouldUseMerchantDatabaseHitWithoutConsultingRulesOrAi() {
        Transaction t = tx(SWIGGY_UPI, Transaction.TransactionType.DEBIT);
        when(merchantLookupService.lookup("SWIGGY")).thenReturn(Optional.of(
                result(10L, 2L, "Food & Dining", CategorizationSource.MERCHANT_DB, "Swiggy")));

        engine.categorizeBatch(List.of(t));

        assertThat(t.getCategoryId()).isEqualTo(2L);
        assertThat(t.getMerchantId()).isEqualTo(10L);
        assertThat(t.getMerchantName()).isEqualTo("Swiggy");
        assertThat(t.getCategorySource()).isEqualTo(CategorizationSource.MERCHANT_DB);
        verify(ruleEngine, never()).match(any());
        verifyNoInteractions(aiStrategy);
    }

    @Test
    void shouldApplyMatchingRuleAndLearnMerchant() {
        Transaction t = tx("POS AMAZON RETAIL 123456", Transaction.TransactionType.DEBIT);
        when(merchantLookupService.lookup("AMAZON RETAIL")).thenReturn(Optional.empty());
        when(ruleEngine.match(any())).thenReturn(Optional.of(
                result(null, 3L, "Shopping", CategorizationSource.RULE_ENGINE, "AMAZON RETAIL")));
        when(merchantLookupService.findOrCreateMerchant("AMAZON RETAIL", 3L, 90)).thenReturn(50L);

        engine.categorizeBatch(List.of(t));

        assertThat(t.getCategoryId()).isEqualTo(3L);
        assertThat(t.getMerchantId()).isEqualTo(50L);
        assertThat(t.getCategorySource()).isEqualTo(CategorizationSource.RULE_ENGINE);
        verifyNoInteractions(aiStrategy);
    }

    @Test
    void shouldFallBackToAiForUnknownMerchant() {
        Transaction t = tx("Misc charges XYZ", Transaction.TransactionType.DEBIT);
        when(ruleEngine.match(any())).thenReturn(Optional.empty());
        when(aiStrategy.categorizeBatch(anyMap())).thenReturn(Map.of(0,
                result(null, 3L, "Shopping", CategorizationSource.AI, "XYZ Store")));
        when(merchantLookupService.findOrCreateMerchant("XYZ Store", 3L, 90)).thenReturn(70L);

        engine.categorizeBatch(List.of(t));

        assertThat(t.getCategoryId()).isEqualTo(3L);
        assertThat(t.getCategorySource()).isEqualTo(CategorizationSource.AI);
        assertThat(t.getMerchantName()).isEqualTo("XYZ Store");
        assertThat(t.getMerchantId()).isEqualTo(70L);
    }

    @Test
    void shouldDefaultToOtherWhenAiFails() {
        Transaction t = tx("Misc charges XYZ", Transaction.TransactionType.DEBIT);
        when(ruleEngine.match(any())).thenReturn(Optional.empty());
        when(aiStrategy.categorizeBatch(anyMap())).thenReturn(Map.of());

        engine.categorizeBatch(List.of(t));

        assertThat(t.getCategoryId()).isEqualTo(99L);
        assertThat(t.getCategoryConfidence()).isZero();
        assertThat(t.getCategoryReason()).contains("defaulted to Other");
    }

    @Test
    void shouldSendOnlyUnresolvedTransactionsToAiWithOriginalIndices() {
        Transaction known = tx(SWIGGY_UPI, Transaction.TransactionType.DEBIT);
        Transaction unknown = tx("Misc charges XYZ", Transaction.TransactionType.DEBIT);
        when(merchantLookupService.lookup("SWIGGY")).thenReturn(Optional.of(
                result(10L, 2L, "Food & Dining", CategorizationSource.MERCHANT_DB, "Swiggy")));
        when(ruleEngine.match(any())).thenReturn(Optional.empty());
        when(aiStrategy.categorizeBatch(aiBatchCaptor.capture())).thenReturn(Map.of(1,
                result(null, 3L, "Shopping", CategorizationSource.AI, null)));

        engine.categorizeBatch(List.of(known, unknown));

        assertThat(aiBatchCaptor.getValue()).containsOnlyKeys(1);
        assertThat(aiBatchCaptor.getValue().get(1).originalDescription()).isEqualTo("Misc charges XYZ");
        assertThat(known.getCategoryId()).isEqualTo(2L);
        assertThat(unknown.getCategoryId()).isEqualTo(3L);
    }

    @Test
    void shouldTagCreditsRecurringWithinBatchAsIncome() {
        Transaction salaryJan = tx("SALARY ACME CORP", Transaction.TransactionType.CREDIT);
        Transaction salaryFeb = tx("salary acme corp", Transaction.TransactionType.CREDIT);

        engine.categorizeBatch(List.of(salaryJan, salaryFeb));

        assertThat(List.of(salaryJan, salaryFeb)).allSatisfy(t -> {
            assertThat(t.getCategoryId()).isEqualTo(1L);
            assertThat(t.getCategorySource()).isEqualTo(CategorizationSource.RULE_ENGINE);
            assertThat(t.getCategoryReason()).isEqualTo("Recurring credit auto-tagged as Income");
        });
        verifyNoInteractions(aiStrategy);
    }

    @Test
    void shouldTagCreditSeenInEarlierImportsAsIncome() {
        Transaction interest = tx("Interest credit", Transaction.TransactionType.CREDIT);
        when(transactionRepository.countByUserIdAndDescriptionIgnoreCaseAndType(
                USER, "Interest credit", Transaction.TransactionType.CREDIT)).thenReturn(1L);

        engine.categorizeBatch(List.of(interest));

        assertThat(interest.getCategoryId()).isEqualTo(1L);
    }

    @Test
    void shouldPreserveUserSuppliedMerchantName() {
        Transaction t = tx(SWIGGY_UPI, Transaction.TransactionType.DEBIT);
        t.setMerchantName("Office lunch");
        when(merchantLookupService.lookup("SWIGGY")).thenReturn(Optional.of(
                result(10L, 2L, "Food & Dining", CategorizationSource.MERCHANT_DB, "Swiggy")));

        engine.categorizeBatch(List.of(t));

        assertThat(t.getMerchantName()).isEqualTo("Office lunch");
    }

    @Test
    void shouldSaveCategorizedTransactionsAndEvictAnalyticsCache() {
        Transaction t = tx(SWIGGY_UPI, Transaction.TransactionType.DEBIT);
        when(merchantLookupService.lookup("SWIGGY")).thenReturn(Optional.of(
                result(10L, 2L, "Food & Dining", CategorizationSource.MERCHANT_DB, "Swiggy")));
        List<Transaction> batch = new ArrayList<>(List.of(t));

        engine.categorizeAndSave(batch);

        verify(transactionRepository).saveAll(batch);
        verify(analyticsService).evictUserCache(USER);
    }

    @Test
    void shouldDoNothingForEmptyBatch() {
        engine.categorizeAndSave(List.of());

        verifyNoInteractions(transactionRepository, analyticsService, aiStrategy);
    }

    @Test
    void shouldRecategorizeSingleTransactionAndReturnCategoryName() {
        Transaction t = tx("Misc charges XYZ", Transaction.TransactionType.DEBIT);
        when(ruleEngine.match(any())).thenReturn(Optional.empty());
        when(aiStrategy.categorizeBatch(anyMap())).thenReturn(Map.of());

        String category = engine.recategorizeAndSave(t);

        assertThat(category).isEqualTo("Other");
        assertThat(t.getCategoryId()).isEqualTo(99L);
        verify(transactionRepository).save(t);
        verify(analyticsService).evictUserCache(USER);
    }
}
