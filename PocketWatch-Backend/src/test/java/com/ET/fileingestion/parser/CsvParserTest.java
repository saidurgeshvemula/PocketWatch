package com.ET.fileingestion.parser;

import com.ET.fileingestion.dto.ParsedTransaction;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CsvParserTest {

    private final CsvParser parser = new CsvParser();

    private List<ParsedTransaction> parse(String csv) throws IOException {
        return parser.parse(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void shouldParseGenericCsvWithAmountAndTypeColumns() throws IOException {
        List<ParsedTransaction> result = parse("""
                Date,Description,Amount,Type
                05/01/2024,Swiggy order,450.00,DR
                06/01/2024,Salary credit,50000.00,CR
                """);

        assertThat(result).hasSize(2);
        assertThat(result.get(0).getTransactionDate()).isEqualTo(LocalDate.of(2024, 1, 5));
        assertThat(result.get(0).getDescription()).isEqualTo("Swiggy order");
        assertThat(result.get(0).getAmount()).isEqualByComparingTo("450.00");
        assertThat(result.get(0).getRawType()).isEqualTo("DR");
        assertThat(result.get(1).getRawType()).isEqualTo("CR");
        assertThat(result.get(1).getAmount()).isEqualByComparingTo("50000.00");
    }

    @Test
    void shouldParseSplitDebitAndCreditColumnsInGenericFormat() throws IOException {
        List<ParsedTransaction> result = parse("""
                Date,Description,Debit,Credit
                05/01/2024,Amazon purchase,1200.50,
                06/01/2024,Refund,,300.00
                """);

        assertThat(result).hasSize(2);
        assertThat(result.get(0).getRawType()).isEqualTo("DR");
        assertThat(result.get(0).getAmount()).isEqualByComparingTo("1200.50");
        assertThat(result.get(1).getRawType()).isEqualTo("CR");
        assertThat(result.get(1).getAmount()).isEqualByComparingTo("300.00");
    }

    @Test
    void shouldParseHdfcFormat() throws IOException {
        List<ParsedTransaction> result = parse("""
                Date,Narration,Chq./Ref.No.,Value Dt,Withdrawal Amt.,Deposit Amt.,Closing Balance
                01/04/2024,UPI-SWIGGY-swiggy@icici,0000412345678901,01/04/2024,350.00,,10000.00
                02/04/2024,NEFT CR-ACME CORP-SALARY,0000000000000001,02/04/2024,,75000.00,85000.00
                """);

        assertThat(result).hasSize(2);
        assertThat(result.get(0).getDescription()).isEqualTo("UPI-SWIGGY-swiggy@icici");
        assertThat(result.get(0).getRawType()).isEqualTo("DR");
        assertThat(result.get(0).getAmount()).isEqualByComparingTo("350.00");
        assertThat(result.get(1).getRawType()).isEqualTo("CR");
        assertThat(result.get(1).getAmount()).isEqualByComparingTo("75000.00");
    }

    @Test
    void shouldParseSbiFormat() throws IOException {
        List<ParsedTransaction> result = parse("""
                Txn Date,Value Date,Description,Ref No./Cheque No.,Debit,Credit,Balance
                10/03/2024,10/03/2024,TO TRANSFER-UPI/DR/407012345678/ZOMATO,407012345678,560.00,,5000.00
                11/03/2024,11/03/2024,BY TRANSFER-INTEREST,,,120.00,5120.00
                """);

        assertThat(result).hasSize(2);
        assertThat(result.get(0).getTransactionDate()).isEqualTo(LocalDate.of(2024, 3, 10));
        assertThat(result.get(0).getRawType()).isEqualTo("DR");
        assertThat(result.get(0).getAmount()).isEqualByComparingTo("560.00");
        assertThat(result.get(1).getRawType()).isEqualTo("CR");
        assertThat(result.get(1).getAmount()).isEqualByComparingTo("120.00");
    }

    @Test
    void shouldParseIciciFormatUsingCrDrColumn() throws IOException {
        List<ParsedTransaction> result = parse("""
                Transaction Date,Transaction Remarks,Amount(INR),CR/DR
                15/02/2024,UPI/FLIPKART/Payment,2499.00,DR
                16/02/2024,Salary Feb,60000.00,CR
                """);

        assertThat(result).extracting(ParsedTransaction::getRawType).containsExactly("DR", "CR");
        assertThat(result.get(0).getDescription()).isEqualTo("UPI/FLIPKART/Payment");
        assertThat(result.get(1).getAmount()).isEqualByComparingTo("60000.00");
    }

    @Test
    void shouldParseAxisFormat() throws IOException {
        List<ParsedTransaction> result = parse("""
                Tran Date,CHQNO,PARTICULARS,DR,CR,BAL,SOL
                20/05/2024,,POS AMAZON RETAIL,999.00,,4000.00,1234
                21/05/2024,,NEFT-SALARY,,45000.00,49000.00,1234
                """);

        assertThat(result).hasSize(2);
        assertThat(result.get(0).getDescription()).isEqualTo("POS AMAZON RETAIL");
        assertThat(result.get(0).getRawType()).isEqualTo("DR");
        assertThat(result.get(1).getRawType()).isEqualTo("CR");
    }

    @Test
    void shouldParseValueDateFormatAndCollapseWhitespaceInDetails() throws IOException {
        List<ParsedTransaction> result = parse("""
                Post Date,Value Date,Details,Cheque No,Debit,Credit,Balance
                01/06/2024,01/06/2024,"UPI   PAYMENT    TO  UBER",,250.00,,1000.00
                """);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getDescription()).isEqualTo("UPI PAYMENT TO UBER");
        assertThat(result.get(0).getRawType()).isEqualTo("DR");
    }

    @Test
    void shouldSkipMetadataRowsBeforeHeader() throws IOException {
        List<ParsedTransaction> result = parse("""
                Bank Statement
                Account Holder: Jane Doe
                Statement Period: January 2024

                Date,Description,Amount,Type
                05/01/2024,Coffee,120.00,DR
                """);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getDescription()).isEqualTo("Coffee");
    }

    @Test
    void shouldReadHeadersCaseInsensitivelyAndDefaultToDebitWithoutTypeColumn() throws IOException {
        List<ParsedTransaction> result = parse("""
                DATE,DESCRIPTION,AMOUNT
                2024-01-05,Coffee Shop,150.00
                """);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getTransactionDate()).isEqualTo(LocalDate.of(2024, 1, 5));
        assertThat(result.get(0).getRawType()).isEqualTo("DR");
    }

    @Test
    void shouldParseSupportedNumericDateFormats() throws IOException {
        List<ParsedTransaction> result = parse("""
                Date,Description,Amount,Type
                05/01/2024,Slash day-first,1.00,DR
                05-01-2024,Dash day-first,2.00,DR
                2024-01-05,ISO,3.00,DR
                12/25/2024,US fallback when day-first impossible,4.00,DR
                """);

        assertThat(result).extracting(ParsedTransaction::getTransactionDate).containsExactly(
                LocalDate.of(2024, 1, 5),
                LocalDate.of(2024, 1, 5),
                LocalDate.of(2024, 1, 5),
                LocalDate.of(2024, 12, 25));
    }

    @Test
    void shouldStripCurrencySymbolsThousandSeparatorsAndSign() throws IOException {
        List<ParsedTransaction> result = parse("""
                Date,Description,Amount,Type
                05/01/2024,Rent,"₹1,25,000.50",DR
                06/01/2024,Reversal,-500.00,DR
                """);

        assertThat(result.get(0).getAmount()).isEqualByComparingTo("125000.50");
        assertThat(result.get(1).getAmount()).isEqualByComparingTo("500.00");
        assertThat(result.get(1).getRawAmount()).isEqualTo("-500.00");
    }

    @Test
    void shouldReturnEmptyListForEmptyOrHeaderOnlyCsv() throws IOException {
        assertThat(parse("")).isEmpty();
        assertThat(parse("Date,Description,Amount,Type\n")).isEmpty();
    }

    @Test
    void shouldSkipMalformedRowsAndKeepValidOnes() throws IOException {
        List<ParsedTransaction> result = parse("""
                Date,Description,Amount,Type
                not-a-date,Bad date,100.00,DR
                05/01/2024,Bad amount,abc,DR
                06/01/2024,,50.00,DR
                07/01/2024,Valid row,75.00,DR
                """);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getDescription()).isEqualTo("Valid row");
    }

    @Test
    void shouldReturnNoTransactionsWhenAmountColumnsAreMissing() throws IOException {
        assertThat(parse("""
                Date,Description
                05/01/2024,Coffee
                """)).isEmpty();
    }
}
