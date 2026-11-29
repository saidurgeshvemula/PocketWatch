package com.ET.support;

import com.ET.ai.chat.repository.AIChatRepository;
import com.ET.ai.client.OpenAIClient;
import com.ET.categorization.merchant.MerchantAliasRepository;
import com.ET.categorization.merchant.MerchantRepository;
import com.ET.categorization.rules.CategoryRuleRepository;
import com.ET.category.repository.CategoryRepository;
import com.ET.fileingestion.repository.FileUploadRepository;
import com.ET.security.JwtTokenProvider;
import com.ET.transaction.entity.BankAccount;
import com.ET.transaction.entity.Transaction;
import com.ET.transaction.repository.BankAccountRepository;
import com.ET.transaction.repository.TransactionRepository;
import com.ET.user.entity.User;
import com.ET.user.repository.UserRepository;
import com.ET.user.repository.VerificationTokenRepository;
import com.ET.user.service.EmailService;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;

/**
 * Base for full-stack API tests: real Spring Security, real JPA on an isolated
 * in-memory H2 database, MockMvc. Only the outbound integrations (LLM provider
 * and SendGrid) are replaced with mocks so no network call can ever happen.
 */
@SpringBootTest(properties = {
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:pocketwatch-${random.uuid};DB_CLOSE_DELAY=-1;MODE=MySQL"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class AbstractIntegrationTest {

    protected static final String AUTH = "Authorization";
    protected static final String PASSWORD = "Password123!";

    /** BCrypt(12) is slow; hash the shared fixture password once per JVM. */
    private static String cachedPasswordHash;

    @Autowired protected MockMvc mockMvc;
    @Autowired protected JwtTokenProvider jwtTokenProvider;
    @Autowired protected PasswordEncoder passwordEncoder;
    @Autowired protected CacheManager cacheManager;

    @Autowired protected UserRepository userRepository;
    @Autowired protected VerificationTokenRepository tokenRepository;
    @Autowired protected BankAccountRepository bankAccountRepository;
    @Autowired protected TransactionRepository transactionRepository;
    @Autowired protected CategoryRepository categoryRepository;
    @Autowired protected CategoryRuleRepository categoryRuleRepository;
    @Autowired protected MerchantRepository merchantRepository;
    @Autowired protected MerchantAliasRepository merchantAliasRepository;
    @Autowired protected AIChatRepository chatRepository;
    @Autowired protected FileUploadRepository fileUploadRepository;

    @MockitoBean protected OpenAIClient openAIClient;
    @MockitoBean protected EmailService emailService;

    @BeforeEach
    void resetDatabaseAndCaches() {
        chatRepository.deleteAll();
        fileUploadRepository.deleteAll();
        transactionRepository.deleteAll();
        bankAccountRepository.deleteAll();
        tokenRepository.deleteAll();
        merchantAliasRepository.deleteAll();
        merchantRepository.deleteAll();
        categoryRuleRepository.deleteAll();
        categoryRepository.deleteAll();
        userRepository.deleteAll();
        for (String name : cacheManager.getCacheNames()) {
            Cache cache = cacheManager.getCache(name);
            if (cache != null) {
                cache.clear();
            }
        }
    }

    protected User createUser(String email, boolean verified) {
        if (cachedPasswordHash == null) {
            cachedPasswordHash = passwordEncoder.encode(PASSWORD);
        }
        return userRepository.save(User.builder()
                .email(email)
                .fullName("Test " + email)
                .passwordHash(cachedPasswordHash)
                .role(User.Role.USER)
                .isActive(true)
                .emailVerified(verified)
                .build());
    }

    protected String bearer(User user) {
        return "Bearer " + jwtTokenProvider.generateAccessToken(
                user.getEmail(), user.getId(), user.getRole().name(), user.getTokenVersion());
    }

    protected BankAccount createAccount(Long userId, String nickname) {
        return bankAccountRepository.save(BankAccount.builder()
                .userId(userId).nickname(nickname).bankName("HDFC")
                .accountType(BankAccount.AccountType.SAVINGS)
                .build());
    }

    protected Transaction saveDebit(Long userId, Long accountId, LocalDate date, String description, String amount) {
        return transactionRepository.save(TestTransactions.debit(userId, accountId, date, description, amount));
    }

    protected Transaction saveCredit(Long userId, Long accountId, LocalDate date, String description, String amount) {
        return transactionRepository.save(TestTransactions.credit(userId, accountId, date, description, amount));
    }
}
