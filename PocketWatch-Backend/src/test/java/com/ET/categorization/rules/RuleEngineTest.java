package com.ET.categorization.rules;

import com.ET.categorization.dto.CategorizationResult;
import com.ET.categorization.dto.CategorizationSource;
import com.ET.categorization.dto.ExtractedMerchantInfo;
import com.ET.categorization.dto.PaymentMode;
import com.ET.category.entity.Category;
import com.ET.category.repository.CategoryRepository;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RuleEngineTest {

    private static final Category FOOD = Category.builder().id(1L).name("Food & Dining").build();
    private static final Category SHOPPING = Category.builder().id(2L).name("Shopping").build();
    private static final Category TRANSFERS = Category.builder().id(3L).name("Transfers").build();
    private static final Category SUBSCRIPTIONS = Category.builder().id(5L).name("Subscriptions").build();
    private static final Category UTILITIES = Category.builder().id(6L).name("Utilities").build();

    @Mock private CategoryRuleRepository ruleRepository;
    @Mock private CategoryRepository categoryRepository;

    @InjectMocks
    private RuleEngine ruleEngine;

    private static CategoryRule rule(String keyword, Long categoryId, int priority) {
        return CategoryRule.builder().keyword(keyword).categoryId(categoryId).priority(priority).build();
    }

    private static ExtractedMerchantInfo info(String merchantRaw, String cleaned) {
        return new ExtractedMerchantInfo(cleaned, cleaned, merchantRaw, PaymentMode.UPI, null, null,
                merchantRaw != null);
    }

    /** Rules are passed already sorted by priority DESC, as the repository returns them. */
    private void load(List<CategoryRule> rulesByPriorityDesc, List<Category> categories) {
        when(ruleRepository.findAllByOrderByPriorityDesc()).thenReturn(rulesByPriorityDesc);
        when(categoryRepository.findAll()).thenReturn(categories);
        ruleEngine.refresh();
    }

    private Long categoryIdOf(Optional<CategorizationResult> result) {
        assertThat(result).isPresent();
        return result.get().categoryId();
    }

    @Test
    void shouldMatchRuleKeywordInMerchantName() {
        load(List.of(rule("SWIGGY", 1L, 10)), List.of(FOOD, TRANSFERS));

        Optional<CategorizationResult> result = ruleEngine.match(info("Swiggy", "UPI/DR/Swiggy"));

        assertThat(result).isPresent();
        assertThat(result.get().categoryId()).isEqualTo(1L);
        assertThat(result.get().categoryName()).isEqualTo("Food & Dining");
        assertThat(result.get().source()).isEqualTo(CategorizationSource.RULE_ENGINE);
        assertThat(result.get().confidence()).isEqualTo(CategorizationResult.RULE_ENGINE_CONFIDENCE);
        assertThat(result.get().reason()).contains("SWIGGY");
    }

    @Test
    void shouldMatchKeywordCaseInsensitivelyInDescriptionWhenMerchantMissing() {
        load(List.of(rule("zomato", 1L, 10)), List.of(FOOD));

        assertThat(categoryIdOf(ruleEngine.match(info(null, "POS Zomato Order")))).isEqualTo(1L);
    }

    @Test
    void shouldApplyHigherPriorityRuleFirst() {
        load(List.of(rule("AMAZON PRIME", 5L, 100), rule("AMAZON", 2L, 10)),
                List.of(SHOPPING, SUBSCRIPTIONS));

        assertThat(categoryIdOf(ruleEngine.match(info("AMAZON PRIME VIDEO", "AMAZON PRIME VIDEO")))).isEqualTo(5L);
        assertThat(categoryIdOf(ruleEngine.match(info("AMAZON RETAIL", "AMAZON RETAIL")))).isEqualTo(2L);
    }

    @Test
    void shouldReturnEmptyWhenNoRuleMatches() {
        load(List.of(rule("SWIGGY", 1L, 10)), List.of(FOOD));

        assertThat(ruleEngine.match(info("IRCTC", "IRCTC TICKET"))).isEmpty();
    }

    @Test
    void shouldFallBackToOtherNameWhenRuleCategoryIsUnknown() {
        load(List.of(rule("MYSTERY", 42L, 1)), List.of(FOOD));

        Optional<CategorizationResult> result = ruleEngine.match(info("MYSTERY SHOP", "MYSTERY SHOP"));

        assertThat(result).isPresent();
        assertThat(result.get().categoryName()).isEqualTo("Other");
    }

    @Test
    void shouldCategorizeTransferToIndividualAsTransfers() {
        load(List.of(), List.of(FOOD, TRANSFERS));

        Optional<CategorizationResult> result = ruleEngine.match(info("MR RAHUL SHARMA", "UPI/MR RAHUL SHARMA"));

        assertThat(categoryIdOf(result)).isEqualTo(3L);
        assertThat(result.get().reason()).isEqualTo("Personal UPI transfer to an individual");
    }

    @Test
    void shouldCategorizeUnnamedBankAccountTransferAsTransfers() {
        load(List.of(), List.of(TRANSFERS));

        Optional<CategorizationResult> result = ruleEngine.match(info("BANK ACCOUNT", "UPI/BANK ACCOUNT"));

        assertThat(categoryIdOf(result)).isEqualTo(3L);
        assertThat(result.get().reason()).isEqualTo("Transfer to a bank account (no named payee)");
    }

    @Test
    void shouldSkipPersonalTransferDetectionWhenTransfersCategoryIsMissing() {
        load(List.of(), List.of(FOOD));

        assertThat(ruleEngine.match(info("MR RAHUL SHARMA", "UPI/MR RAHUL SHARMA"))).isEmpty();
    }

    @Test
    void shouldReturnEmptyForBlankInput() {
        load(List.of(rule("SWIGGY", 1L, 10)), List.of(FOOD));

        assertThat(ruleEngine.match(info(null, ""))).isEmpty();
    }

    /**
     * KNOWN BUG: PERSONAL_HONORIFIC is "^(MR|MRS|MISS|MS|DR)\.?\s*[A-Z]" - the "\s*"
     * allows ZERO spaces, so any merchant starting with MS/MR/DR followed by a letter
     * (MSEDCL electricity board, DREAM11, DRUNKEN MONKEY...) is classified as a personal
     * Transfer before the keyword rules are ever consulted.
     */
    @Test
    void shouldNotTreatMerchantStartingWithHonorificLettersAsPersonalTransfer() {
        load(List.of(rule("MSEDCL", 6L, 10)), List.of(UTILITIES, TRANSFERS));

        assertThat(categoryIdOf(ruleEngine.match(info("MSEDCL ELECTRICITY", "BBPS/MSEDCL ELECTRICITY"))))
                .isEqualTo(3L);
    }
}
