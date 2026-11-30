-- Commerce V3 P5. Additive only; V1-V39 immutable. Controlled schema/contract switch required.
CREATE TABLE product_review (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 product_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 rating INT NOT NULL, title VARCHAR(60) NOT NULL, body VARCHAR(2000) NOT NULL,
 status VARCHAR(12) NOT NULL DEFAULT 'PENDING', is_demo BOOLEAN NOT NULL DEFAULT FALSE,
 helpful_count INT NOT NULL DEFAULT 0, report_open_count INT NOT NULL DEFAULT 0,
 reply_body VARCHAR(2000) NULL, reply_by INT NULL, reply_at DATETIME(6) NULL,
 version INT NOT NULL DEFAULT 1, created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), deleted_at DATETIME(6) NULL,
 UNIQUE KEY uq_review_owner(product_id,customer_id),
 FOREIGN KEY(product_id) REFERENCES catalog_product(id), FOREIGN KEY(customer_id) REFERENCES customer(id),
 FOREIGN KEY(reply_by) REFERENCES user(id),
 CHECK(rating BETWEEN 1 AND 5 AND helpful_count>=0 AND report_open_count>=0 AND version>=1),
 CHECK(status IN ('PENDING','APPROVED','REJECTED','HIDDEN','DELETED')),
 CHECK((status='DELETED' AND deleted_at IS NOT NULL AND title='' AND body='' AND reply_body IS NULL) OR (status<>'DELETED' AND deleted_at IS NULL)),
 INDEX ix_review_public(product_id,status,created_at,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE product_review_image (
 review_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, position INT NOT NULL,
 object_key VARCHAR(240) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
 width INT NOT NULL, height INT NOT NULL, sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 content_type VARCHAR(20) NOT NULL, size_bytes INT NOT NULL,
 PRIMARY KEY(review_id,position), FOREIGN KEY(review_id) REFERENCES product_review(id),
 CHECK(position BETWEEN 0 AND 2 AND width BETWEEN 1 AND 4096 AND height BETWEEN 1 AND 4096 AND size_bytes BETWEEN 1 AND 5242880)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE review_vote (
 review_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 PRIMARY KEY(review_id,customer_id), FOREIGN KEY(review_id) REFERENCES product_review(id), FOREIGN KEY(customer_id) REFERENCES customer(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE review_report (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 review_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 reason VARCHAR(24) NOT NULL, note VARCHAR(500) NOT NULL, status VARCHAR(8) NOT NULL DEFAULT 'OPEN',
 handled_by INT NULL, handled_at DATETIME(6) NULL, created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 UNIQUE KEY uq_report_owner(review_id,customer_id),
 FOREIGN KEY(review_id) REFERENCES product_review(id), FOREIGN KEY(customer_id) REFERENCES customer(id), FOREIGN KEY(handled_by) REFERENCES user(id),
 CHECK(reason IN ('SPAM','ABUSE','INAPPROPRIATE','OTHER')), CHECK(status IN ('OPEN','DISMISS','HIDE')),
 INDEX ix_review_report(review_id,status,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE review_audit (
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 review_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 actor_id INT NOT NULL, action VARCHAR(24) NOT NULL, fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 before_status VARCHAR(12) NOT NULL, after_status VARCHAR(12) NOT NULL,
 before_version INT NOT NULL, after_version INT NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(review_id) REFERENCES product_review(id), FOREIGN KEY(actor_id) REFERENCES user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE review_command (
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 review_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 PRIMARY KEY(customer_id,request_id), FOREIGN KEY(customer_id) REFERENCES customer(id), FOREIGN KEY(review_id) REFERENCES product_review(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE customer_browsing (
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 product_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 viewed_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 PRIMARY KEY(customer_id,product_id), FOREIGN KEY(customer_id) REFERENCES customer(id), FOREIGN KEY(product_id) REFERENCES catalog_product(id),
 INDEX ix_browsing_recent(customer_id,viewed_at,product_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE customer_personalization (
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY, enabled BOOLEAN NOT NULL DEFAULT TRUE,
 updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), FOREIGN KEY(customer_id) REFERENCES customer(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE product_affinity (
 product_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 other_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, score INT NOT NULL,
 computed_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), PRIMARY KEY(product_id,other_id),
 FOREIGN KEY(product_id) REFERENCES catalog_product(id), FOREIGN KEY(other_id) REFERENCES catalog_product(id), CHECK(product_id<>other_id AND score>=2)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Distinct paths/verbs; read grants never authorize writes or report handling.
INSERT INTO permissions_backend(id,name,description,parent_id,level,url,method,admin_router,code) VALUES
 (407,'評價列表','Commerce V3 評價',NULL,1,'/api/admin/reviews','GET','/admin/reviews','reviews.list'),
 (408,'評價審核','Commerce V3 評價',NULL,1,'/api/admin/reviews/*/moderation','POST',NULL,'reviews.moderate'),
 (409,'商家回覆','Commerce V3 評價',NULL,1,'/api/admin/reviews/*/reply','PUT',NULL,'reviews.reply'),
 (410,'評價檢舉列表','Commerce V3 評價',NULL,1,'/api/admin/review-reports','GET',NULL,'reviews.reports.list'),
 (411,'處理評價檢舉','Commerce V3 評價',NULL,1,'/api/admin/reviews/*/reports/*/handle','POST',NULL,'reviews.reports'),
 (412,'評價詳情','Commerce V3 評價',NULL,1,'/api/admin/reviews/{id:[0-9a-f-]+}','GET',NULL,'reviews.detail'),
 (413,'評價圖片讀取','Commerce V3 評價',NULL,1,'/api/admin/reviews/*/images/*','GET',NULL,'reviews.images.read');
INSERT INTO role_permission(role_id,permission_id) SELECT 1,id FROM permissions_backend WHERE id BETWEEN 407 AND 413;
INSERT INTO role_permission(role_id,permission_id) SELECT 2,id FROM permissions_backend WHERE id IN (407,410,412,413);
