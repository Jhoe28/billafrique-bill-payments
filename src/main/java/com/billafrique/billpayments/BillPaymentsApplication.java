package com.billafrique.billpayments;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class BillPaymentsApplication {

	public static void main(String[] args) {
		SpringApplication.run(BillPaymentsApplication.class, args);
	}

}
