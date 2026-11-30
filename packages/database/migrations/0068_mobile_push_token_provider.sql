ALTER TABLE `mobile_push_tokens` MODIFY COLUMN `token` varchar(512) NOT NULL;--> statement-breakpoint
ALTER TABLE `mobile_push_tokens` MODIFY COLUMN `environment` varchar(10);--> statement-breakpoint
ALTER TABLE `mobile_push_tokens` ADD `provider` varchar(10) DEFAULT 'apns' NOT NULL;