package com.billafrique.billpayments.wallet;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;

/** Seeds a few demo wallets on startup (only if the table is empty). */
@Component
public class WalletSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(WalletSeeder.class);

    private final WalletRepository wallets;

    public WalletSeeder(WalletRepository wallets) {
        this.wallets = wallets;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (wallets.count() > 0) {
            return;
        }
        List<Wallet> seeded = wallets.saveAll(List.of(
                new Wallet("Ada Okafor", new BigDecimal("50000.00"), "NGN"),
                new Wallet("Tunde Bakare", new BigDecimal("10000.00"), "NGN"),
                new Wallet("Chioma Eze", new BigDecimal("500.00"), "NGN")));
        seeded.forEach(w -> log.info("Seeded wallet id={} owner={} balance={} {}",
                w.getId(), w.getOwnerName(), w.getBalance(), w.getCurrency()));
    }
}
