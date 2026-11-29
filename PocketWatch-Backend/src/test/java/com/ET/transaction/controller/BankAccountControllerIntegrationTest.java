package com.ET.transaction.controller;

import com.ET.support.AbstractIntegrationTest;
import com.ET.transaction.entity.BankAccount;
import com.ET.user.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class BankAccountControllerIntegrationTest extends AbstractIntegrationTest {

    private User alice;
    private User bob;

    @BeforeEach
    void users() {
        alice = createUser("alice@example.com", true);
        bob = createUser("bob@example.com", true);
    }

    @Test
    void shouldCreateAccountWithMaskedNumber() throws Exception {
        mockMvc.perform(post("/api/v1/accounts").header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"nickname":"Salary","bankName":"HDFC","accountNumber":"123456789012","accountType":"SAVINGS"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.nickname").value("Salary"))
                .andExpect(jsonPath("$.data.accountNumberMasked").value("********9012"))
                .andExpect(jsonPath("$.data.accountType").value("SAVINGS"));

        assertThat(bankAccountRepository.findByUserIdOrderByCreatedAtDesc(alice.getId())).hasSize(1);
    }

    @Test
    void shouldRejectInvalidAccountPayload() throws Exception {
        mockMvc.perform(post("/api/v1/accounts").header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"nickname":"","bankName":"HDFC","accountNumber":"123456789012345678901","accountType":null}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors.length()").value(3));
    }

    @Test
    void shouldListOnlyOwnAccounts() throws Exception {
        createAccount(alice.getId(), "Alice Salary");
        createAccount(bob.getId(), "Bob Savings");

        mockMvc.perform(get("/api/v1/accounts").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].nickname").value("Alice Salary"));
    }

    @Test
    void shouldReturnNotFoundForAnotherUsersAccount() throws Exception {
        BankAccount bobs = createAccount(bob.getId(), "Bob Savings");

        mockMvc.perform(get("/api/v1/accounts/{id}", bobs.getId()).header(AUTH, bearer(alice)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void shouldUpdateOwnAccountButNotAnotherUsers() throws Exception {
        BankAccount alices = createAccount(alice.getId(), "Old name");
        BankAccount bobs = createAccount(bob.getId(), "Bob Savings");
        String body = """
                {"nickname":"Renamed","bankName":"ICICI","accountType":"CHECKING"}
                """;

        mockMvc.perform(put("/api/v1/accounts/{id}", alices.getId()).header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("Renamed"));

        mockMvc.perform(put("/api/v1/accounts/{id}", bobs.getId()).header(AUTH, bearer(alice))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNotFound());

        assertThat(bankAccountRepository.findById(bobs.getId()).orElseThrow().getNickname())
                .isEqualTo("Bob Savings");
    }

    @Test
    void shouldDeleteOwnAccountButNotAnotherUsers() throws Exception {
        BankAccount alices = createAccount(alice.getId(), "Alice Salary");
        BankAccount bobs = createAccount(bob.getId(), "Bob Savings");

        mockMvc.perform(delete("/api/v1/accounts/{id}", bobs.getId()).header(AUTH, bearer(alice)))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/v1/accounts/{id}", alices.getId()).header(AUTH, bearer(alice)))
                .andExpect(status().isOk());

        assertThat(bankAccountRepository.findById(bobs.getId())).isPresent();
        assertThat(bankAccountRepository.findById(alices.getId())).isEmpty();
    }

    @Test
    void shouldRequireAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/accounts")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/accounts").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"x\",\"bankName\":\"y\",\"accountType\":\"SAVINGS\"}"))
                .andExpect(status().isUnauthorized());
    }
}
