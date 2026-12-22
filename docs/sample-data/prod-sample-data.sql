-- =====================================================================================================
-- DỮ LIỆU MẪU CHO PRODUCTION (BE + AI). Chạy TAY, không nằm trong Liquibase nên deploy không tự chèn.
--
-- Cách dùng
--   1. Điền mật khẩu và hộp thư ở phần CẤU HÌNH. Không commit file sau khi đã điền.
--   2. Chạy cả file bằng psql hoặc DBeaver. Cả file là một giao dịch: lỗi ở đâu thì không ghi gì.
--   3. Có ảnh thì điền link vào phần ẢNH SẢN PHẨM rồi chạy lại cả file. Dữ liệu đã có được bỏ qua,
--      chỉ thêm ảnh mới.
--
-- Mọi dòng mẫu dùng id từ 900001 trở lên nên không đụng dữ liệu thật và dễ lọc.
-- Vector AI không nằm trong file: BE tự tính cho sản phẩm và sở thích ở lượt đồng bộ kế tiếp.
-- =====================================================================================================
BEGIN;

-- ---------------------------------------------------------------------------------------- CẤU HÌNH
-- Mật khẩu chung cho các tài khoản mẫu, tối thiểu 12 ký tự.
SELECT set_config('seed.password', '', true);
-- Hộp thư thật để nhận OTP, ví dụ 'tenban@gmail.com' -> tenban+buyer01@gmail.com.
-- Để trống thì dùng @example.com: đăng nhập được nhưng không nhận được OTP thanh toán.
SELECT set_config('seed.mailbox', '', true);

-- Dùng để băm mật khẩu theo bcrypt giống BE.
CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TEMP TABLE seed_item (
    no int PRIMARY KEY, kind text, category text, seller int, name text, brand text, made text, origin text,
    descr text, condition text, start_price numeric, step numeric, reserve numeric
) ON COMMIT DROP;

INSERT INTO seed_item VALUES
    (1, 'ACTIVE', 'Đồng hồ', 1, 'Đồng hồ cơ Seiko Presage Cocktail Time SRPB43', 'Seiko', '2021', 'Nhật Bản', 'Đồng hồ cơ tự động, mặt số xanh vân tia, đường kính 40.5 mm, dây da, kính Hardlex. Máy chạy ổn định, kèm hộp và thẻ bảo hành.', 'LIKE_NEW', 5000000, 200000, NULL),
    (2, 'ACTIVE', 'Đồng hồ', 1, 'Đồng hồ lặn Citizen Promaster NY0040', 'Citizen', '2019', 'Nhật Bản', 'Đồng hồ lặn tự động chống nước 200 m, vòng bezel xoay một chiều, dây cao su. Vỏ thép có vài vết xước nhẹ.', 'USED', 4000000, 200000, NULL),
    (3, 'ACTIVE', 'Đồng hồ', 1, 'Đồng hồ Tissot Le Locle Powermatic 80', 'Tissot', '2020', 'Thụy Sĩ', 'Đồng hồ cơ tự động dự trữ 80 giờ, kính sapphire, mặt số Guilloche, dây da nâu. Phù hợp trang phục công sở.', 'LIKE_NEW', 9000000, 500000, 11000000),
    (4, 'ACTIVE', 'Đồng hồ', 2, 'Đồng hồ Orient Bambino thế hệ 2', 'Orient', '2022', 'Nhật Bản', 'Đồng hồ cơ cổ điển, mặt số cong màu kem, số La Mã, dây da. Mới nguyên hộp, chưa sử dụng.', 'NEW', 3000000, 100000, NULL),
    (5, 'ACTIVE', 'Máy ảnh & Ống kính', 2, 'Máy ảnh không gương Sony A7 III kèm ống 28-70', 'Sony', '2019', 'Thái Lan', 'Máy ảnh full-frame 24 MP, quay 4K, khoảng 18.000 lần chụp. Kèm ống kính 28-70 mm, hai pin và sạc.', 'USED', 18000000, 500000, NULL),
    (6, 'ACTIVE', 'Máy ảnh & Ống kính', 2, 'Máy ảnh Fujifilm X-T30 II màu bạc', 'Fujifilm', '2022', 'Trung Quốc', 'Máy ảnh APS-C 26 MP, giả lập màu phim, thân máy gọn. Kèm ống kính 15-45 mm, còn hộp.', 'LIKE_NEW', 14000000, 500000, NULL),
    (7, 'ACTIVE', 'Máy ảnh & Ống kính', 1, 'Máy ảnh phim Canon AE-1 Program', 'Canon', '1981', 'Nhật Bản', 'Máy ảnh phim 35 mm, đo sáng hoạt động, ống kính FD 50 mm f/1.8. Đã vệ sinh và thay mút sáng.', 'ANTIQUE', 3500000, 100000, NULL),
    (8, 'ACTIVE', 'Điện thoại & Máy tính bảng', 2, 'iPhone 13 Pro 256GB màu xanh Sierra', 'Apple', '2021', 'Trung Quốc', 'Điện thoại màn hình 120 Hz, ba camera, pin còn 88%. Máy chưa sửa chữa, kèm cáp sạc.', 'USED', 11000000, 300000, NULL),
    (9, 'ACTIVE', 'Điện thoại & Máy tính bảng', 2, 'Samsung Galaxy S23 Ultra 512GB', 'Samsung', '2023', 'Việt Nam', 'Điện thoại camera 200 MP, bút S Pen, pin 5000 mAh. Ngoại hình gần như mới, đủ hộp.', 'LIKE_NEW', 14000000, 300000, 16000000),
    (10, 'ACTIVE', 'Điện thoại & Máy tính bảng', 3, 'iPad Air 5 chip M1 64GB', 'Apple', '2022', 'Trung Quốc', 'Máy tính bảng 10.9 inch, chip M1, dùng tốt với bút Apple Pencil 2. Màn hình không trầy.', 'LIKE_NEW', 9000000, 300000, NULL),
    (11, 'ACTIVE', 'Laptop & Máy tính', 2, 'MacBook Pro 14 inch M1 Pro 16GB/512GB', 'Apple', '2021', 'Trung Quốc', 'Laptop màn hình XDR 120 Hz, chip M1 Pro, chu kỳ sạc 140. Phù hợp lập trình và dựng phim.', 'USED', 24000000, 500000, NULL),
    (12, 'ACTIVE', 'Laptop & Máy tính', 2, 'Laptop ThinkPad X1 Carbon Gen 10', 'Lenovo', '2022', 'Trung Quốc', 'Laptop doanh nhân nặng 1.12 kg, Core i7, RAM 16GB, SSD 512GB. Bàn phím tốt, pin dùng khoảng 8 giờ.', 'LIKE_NEW', 17000000, 500000, NULL),
    (13, 'ACTIVE', 'Laptop & Máy tính', 3, 'Laptop gaming ASUS ROG Zephyrus G14', 'ASUS', '2022', 'Trung Quốc', 'Laptop 14 inch, Ryzen 9, card RTX 3060, màn hình 144 Hz. Có vết xước nhỏ ở nắp máy.', 'USED', 19000000, 500000, NULL),
    (14, 'ACTIVE', 'Âm thanh & Nhạc cụ', 1, 'Mâm đĩa than Technics SL-1200 MK2', 'Technics', '1985', 'Nhật Bản', 'Mâm quay đĩa than truyền động trực tiếp, tốc độ ổn định, kim Shure. Nắp mica có vết xước.', 'ANTIQUE', 12000000, 300000, NULL),
    (15, 'ACTIVE', 'Âm thanh & Nhạc cụ', 1, 'Đàn guitar acoustic Yamaha FG800', 'Yamaha', '2021', 'Indonesia', 'Đàn guitar mặt gỗ vân sam nguyên tấm, âm ấm và vang. Kèm bao đàn và dây dự phòng.', 'LIKE_NEW', 2500000, 100000, NULL),
    (16, 'ACTIVE', 'Âm thanh & Nhạc cụ', 3, 'Tai nghe Sony WH-1000XM5', 'Sony', '2023', 'Malaysia', 'Tai nghe chụp tai chống ồn chủ động, pin 30 giờ, kết nối hai thiết bị. Mới nguyên hộp.', 'NEW', 4000000, 100000, NULL),
    (17, 'ACTIVE', 'Gốm sứ', 3, 'Bình gốm Chu Đậu vẽ hoa sen', 'Chu Đậu', '2015', 'Việt Nam', 'Bình gốm men trắng vẽ lam họa tiết hoa sen, cao 38 cm, làm thủ công. Không nứt, không sứt.', 'NEW', 2000000, 100000, NULL),
    (18, 'ACTIVE', 'Gốm sứ', 3, 'Bộ ấm trà Bát Tràng men rạn', 'Bát Tràng', '2020', 'Việt Nam', 'Bộ ấm trà men rạn gồm một ấm, sáu chén và khay gỗ. Nét vẽ tay cảnh làng quê.', 'NEW', 1000000, 50000, NULL),
    (19, 'ACTIVE', 'Gốm sứ', 3, 'Đĩa sứ men lam vẽ rồng phượng', '', '1950', 'Việt Nam', 'Đĩa sứ men lam đường kính 28 cm, vẽ rồng phượng. Viền có vết sứt nhỏ đã nêu trong ảnh.', 'ANTIQUE', 6000000, 200000, NULL),
    (20, 'ACTIVE', 'Tranh & Thư pháp', 3, 'Tranh sơn dầu Phố cổ Hội An', '', '2018', 'Việt Nam', 'Tranh sơn dầu trên toan 80 x 60 cm, vẽ phố cổ Hội An buổi chiều. Có khung gỗ.', 'NEW', 4000000, 200000, NULL),
    (21, 'ACTIVE', 'Tranh & Thư pháp', 3, 'Tranh sơn mài Cá chép hoa sen', '', '2016', 'Việt Nam', 'Tranh sơn mài thếp vàng 60 x 90 cm, vẽ đàn cá chép và hoa sen. Bề mặt bóng, không bong tróc.', 'LIKE_NEW', 7000000, 200000, 9000000),
    (22, 'ACTIVE', 'Tranh & Thư pháp', 1, 'Thư pháp chữ Tâm trên giấy dó', '', '2022', 'Việt Nam', 'Bức thư pháp chữ Tâm viết tay trên giấy dó, khung tre, kích thước 40 x 60 cm.', 'NEW', 800000, 50000, NULL),
    (23, 'ACTIVE', 'Tượng & Điêu khắc', 3, 'Tượng gỗ hương Phật Di Lặc', '', '2019', 'Việt Nam', 'Tượng Phật Di Lặc bằng gỗ hương nguyên khối, cao 35 cm, chạm khắc tay.', 'NEW', 5000000, 200000, NULL),
    (24, 'ACTIVE', 'Tượng & Điêu khắc', 3, 'Tượng đồng ngựa phi nước đại', '', '2010', 'Việt Nam', 'Tượng đồng đúc thủ công dài 40 cm, màu giả cổ, nặng 6 kg.', 'LIKE_NEW', 4500000, 200000, NULL),
    (25, 'ACTIVE', 'Đồ thủ công mỹ nghệ', 3, 'Hộp trang sức khảm trai', '', '2021', 'Việt Nam', 'Hộp gỗ khảm trai họa tiết hoa điểu, có ba ngăn, lót nhung. Sản phẩm làng nghề Chuyên Mỹ.', 'NEW', 1500000, 50000, NULL),
    (26, 'ACTIVE', 'Đồ thủ công mỹ nghệ', 1, 'Khăn lụa Vạn Phúc dệt hoa văn cổ', 'Vạn Phúc', '2023', 'Việt Nam', 'Khăn lụa tơ tằm dệt hoa văn cổ, dài 180 cm, màu vàng nhạt.', 'NEW', 600000, 50000, NULL),
    (27, 'ACTIVE', 'Trang sức', 1, 'Vòng tay ngọc bích tự nhiên', '', '2020', 'Việt Nam', 'Vòng tay ngọc bích đường kính trong 56 mm, màu xanh đậm, có giấy kiểm định.', 'LIKE_NEW', 8000000, 300000, NULL),
    (28, 'ACTIVE', 'Trang sức', 1, 'Nhẫn bạc đính đá sapphire', '', '2022', 'Thái Lan', 'Nhẫn bạc 925 đính đá sapphire xanh, cỡ 12, kèm hộp.', 'NEW', 2500000, 100000, NULL),
    (29, 'ACTIVE', 'Tiền xu & Tem', 1, 'Bộ tiền xu Đông Dương 1885-1945', '', '1945', 'Đông Dương', 'Bộ 12 đồng xu thời Đông Dương đựng trong khay, có đồng bạc hoa xòe. Tình trạng rõ nét.', 'ANTIQUE', 5000000, 200000, NULL),
    (30, 'ACTIVE', 'Tiền xu & Tem', 3, 'Bộ tem Việt Nam thập niên 1970', '', '1975', 'Việt Nam', 'Album 120 con tem Việt Nam thập niên 1970, tem sống, bảo quản kín.', 'ANTIQUE', 2000000, 100000, NULL),
    (31, 'ACTIVE', 'Đồ sưu tầm khác', 1, 'Máy đánh chữ Olympia SM3', 'Olympia', '1957', 'Đức', 'Máy đánh chữ cơ, phím gõ đều, hộp đựng nguyên bản. Thích hợp trưng bày và sưu tầm.', 'ANTIQUE', 3000000, 100000, NULL),
    (32, 'ACTIVE', 'Đồ sưu tầm khác', 3, 'Mô hình xe Vespa cổ tỉ lệ 1:6', '', '2017', 'Ý', 'Mô hình xe Vespa kim loại tỉ lệ 1:6, chi tiết sơn tay, có hộp trưng bày.', 'LIKE_NEW', 1200000, 50000, NULL),
    (33, 'ENDING', 'Đồng hồ', 1, 'Đồng hồ Casio G-Shock GA-2100', 'Casio', '2023', 'Thái Lan', 'Đồng hồ thể thao vỏ carbon mỏng, chống nước 200 m. Phiên sắp kết thúc, dùng để thử thắng và thanh toán.', 'NEW', 2000000, 100000, NULL),
    (34, 'SCHEDULED', 'Máy ảnh & Ống kính', 2, 'Ống kính Canon RF 50mm f/1.8 STM', 'Canon', '2022', 'Đài Loan', 'Ống kính chân dung nhỏ gọn cho máy Canon RF, lấy nét êm, còn hộp.', 'LIKE_NEW', 2500000, 100000, NULL),
    (35, 'SCHEDULED', 'Tranh & Thư pháp', 3, 'Tranh lụa Thiếu nữ bên hoa huệ', '', '2014', 'Việt Nam', 'Tranh lụa vẽ tay 50 x 70 cm, khung gỗ sồi, màu nhẹ và bền.', 'LIKE_NEW', 3000000, 100000, NULL),
    (36, 'SCHEDULED', 'Laptop & Máy tính', 2, 'Máy tính để bàn Mac mini M2', 'Apple', '2023', 'Trung Quốc', 'Máy tính nhỏ gọn chip M2, RAM 8GB, SSD 256GB, còn bảo hành.', 'LIKE_NEW', 9000000, 300000, NULL),
    (37, 'UNPAID', 'Đồng hồ', 1, 'Đồng hồ Hamilton Khaki Field Mechanical', 'Hamilton', '2021', 'Thụy Sĩ', 'Đồng hồ quân đội lên dây tay 38 mm, kính sapphire, dây vải NATO.', 'LIKE_NEW', 7000000, 300000, NULL),
    (38, 'AWAIT', 'Máy ảnh & Ống kính', 2, 'Máy ảnh Nikon Z5 thân máy', 'Nikon', '2021', 'Thái Lan', 'Máy ảnh full-frame 24 MP, hai khe thẻ, khoảng 9.000 lần chụp.', 'USED', 13000000, 500000, NULL),
    (39, 'DELIVERY', 'Điện thoại & Máy tính bảng', 2, 'Google Pixel 7 128GB', 'Google', '2022', 'Việt Nam', 'Điện thoại Android gốc, camera tốt, pin còn 92%.', 'USED', 6000000, 200000, NULL),
    (40, 'REVIEWED', 'Laptop & Máy tính', 2, 'Laptop Dell XPS 13 9310', 'Dell', '2021', 'Trung Quốc', 'Laptop 13 inch viền mỏng, Core i7, RAM 16GB, SSD 512GB.', 'USED', 13000000, 500000, NULL),
    (41, 'UNPAID2', 'Gốm sứ', 3, 'Lọ hoa gốm Phù Lãng men da lươn', 'Phù Lãng', '2018', 'Việt Nam', 'Lọ hoa gốm Phù Lãng cao 45 cm, men da lươn, đắp nổi hoa sen.', 'NEW', 1500000, 100000, NULL),
    (42, 'DISPUTED', 'Tranh & Thư pháp', 3, 'Tranh khắc gỗ Đông Hồ Đám cưới chuột', 'Đông Hồ', '2019', 'Việt Nam', 'Tranh khắc gỗ in trên giấy điệp, khung 40 x 60 cm.', 'NEW', 900000, 50000, NULL),
    (43, 'DONE', 'Trang sức', 1, 'Dây chuyền ngọc trai Phú Quốc', '', '2022', 'Việt Nam', 'Dây chuyền ngọc trai nuôi Phú Quốc, hạt 7-8 mm, khóa bạc.', 'NEW', 5000000, 200000, NULL),
    (44, 'NORESERVE', 'Âm thanh & Nhạc cụ', 1, 'Loa JBL L100 Classic cũ', 'JBL', '1978', 'Mỹ', 'Cặp loa kệ sách cổ điển, màng loa thay mới, thùng gỗ óc chó.', 'ANTIQUE', 15000000, 500000, 30000000),
    (45, 'CANCELLED', 'Tượng & Điêu khắc', 3, 'Tượng đá Non Nước hình sư tử', 'Non Nước', '2020', 'Việt Nam', 'Tượng đá cẩm thạch cao 50 cm, chạm tay tại làng đá Non Nước.', 'NEW', 4000000, 200000, NULL),
    (46, 'PAUSED', 'Đồ sưu tầm khác', 1, 'Bật lửa Zippo sản xuất năm 1968', 'Zippo', '1968', 'Mỹ', 'Bật lửa Zippo khắc hình bản đồ, hoạt động tốt, có vết mòn theo thời gian.', 'ANTIQUE', 2000000, 100000, NULL),
    (47, 'PENDING_REVIEW', 'Tiền xu & Tem', 1, 'Đồng bạc hoa xòe 1908', '', '1908', 'Đông Dương', 'Đồng bạc hoa xòe nặng 27 g, nét rõ, đựng trong hộp bảo quản.', 'ANTIQUE', 1500000, 50000, NULL),
    (48, 'PENDING_REVIEW', 'Âm thanh & Nhạc cụ', 2, 'Bàn phím nhạc Casio CT-S300', 'Casio', '2021', 'Trung Quốc', 'Bàn phím 61 phím cảm ứng lực, nhiều tiếng nhạc cụ, kèm nguồn.', 'LIKE_NEW', 2500000, 100000, NULL),
    (49, 'AUCTION_DRAFT', 'Điện thoại & Máy tính bảng', 3, 'Máy đọc sách Kindle Paperwhite 5', 'Amazon', '2022', 'Trung Quốc', 'Máy đọc sách 6.8 inch, đèn vàng, chống nước, kèm bao da.', 'LIKE_NEW', 2000000, 50000, NULL),
    (50, 'NO_AUCTION', 'Đồng hồ', 1, 'Đồng hồ quả quýt Molnija', 'Molnija', '1975', 'Liên Xô', 'Đồng hồ quả quýt lên dây tay, nắp khắc hình tàu hỏa, chạy tốt.', 'ANTIQUE', NULL, NULL, NULL),
    (51, 'NO_AUCTION', 'Gốm sứ', 3, 'Bộ chén sứ Minh Long vẽ tay', 'Minh Long', '2021', 'Việt Nam', 'Bộ sáu chén sứ trắng vẽ tay viền vàng, còn nguyên hộp.', 'NEW', NULL, NULL, NULL),
    (52, 'P_PENDING', 'Máy ảnh & Ống kính', 2, 'Máy quay hành động GoPro Hero 11', 'GoPro', '2022', 'Trung Quốc', 'Máy quay 5.3K chống rung, kèm hai pin và gậy cầm tay.', 'LIKE_NEW', NULL, NULL, NULL),
    (53, 'P_PENDING', 'Đồ thủ công mỹ nghệ', 3, 'Giỏ mây đan thủ công Phú Vinh', 'Phú Vinh', '2023', 'Việt Nam', 'Giỏ mây đan tay, quai da, lót vải bên trong.', 'NEW', NULL, NULL, NULL),
    (54, 'P_REJECTED', 'Đồ sưu tầm khác', 1, 'Áo đấu có chữ ký cầu thủ', '', '2018', 'Việt Nam', 'Áo đấu có chữ ký, chưa có giấy xác nhận nguồn gốc.', 'USED', NULL, NULL, NULL),
    (55, 'P_SUPPLEMENT', 'Trang sức', 1, 'Lắc tay vàng 18K', '', '2021', 'Việt Nam', 'Lắc tay vàng 18K nặng 5 chỉ, cần bổ sung giấy kiểm định.', 'LIKE_NEW', NULL, NULL, NULL),
    (56, 'P_DRAFT', 'Đồng hồ', 1, 'Đồng hồ treo tường Odo cổ', 'Odo', '1950', 'Pháp', 'Đồng hồ treo tường vỏ gỗ, đánh chuông theo giờ. Bản nháp để thử tải ảnh và AI kiểm tra ảnh.', 'ANTIQUE', NULL, NULL, NULL),
    (57, 'P_DRAFT', 'Laptop & Máy tính', 2, 'Bàn phím cơ Keychron K2', 'Keychron', '2022', 'Trung Quốc', 'Bàn phím cơ không dây 75%, switch nâu. Bản nháp để thử tải ảnh và AI kiểm tra ảnh.', 'LIKE_NEW', NULL, NULL, NULL);

CREATE TEMP SEQUENCE seed_id START 900001;

-- ------------------------------------------------------------------ Hàm tạm, làm đúng luồng tiền của BE
CREATE FUNCTION pg_temp.tx(p_user bigint, p_type text, p_amount numeric, p_at timestamp, p_deposit bigint DEFAULT NULL,
    p_payment bigint DEFAULT NULL, p_desc text DEFAULT NULL, p_gateway text DEFAULT NULL, p_ref text DEFAULT NULL) RETURNS void
LANGUAGE plpgsql AS $$
DECLARE
    v_sign int := CASE WHEN p_type IN ('TOPUP', 'BID_REFUND', 'DEPOSIT_RELEASE', 'REFUND') THEN 1 ELSE -1 END;
    v_balance numeric;
BEGIN
    UPDATE wallet SET coin_balance = coin_balance + v_sign * p_amount WHERE user_id = p_user RETURNING coin_balance INTO v_balance;
    IF v_balance IS NULL OR v_balance < 0 THEN
        RAISE EXCEPTION 'Ví của user % không đủ cho % %', p_user, p_type, p_amount;
    END IF;
    INSERT INTO wallet_transaction (id, wallet_id, deposit_id, payment_id, transaction_type, amount, status, created_at, reference_code, gateway, description)
    SELECT nextval('seed_id'), id, p_deposit, p_payment, p_type, p_amount, 'SUCCESS', p_at, p_ref, p_gateway, p_desc FROM wallet WHERE user_id = p_user;
END $$;

CREATE FUNCTION pg_temp.join_auction(p_auction bigint, p_user bigint, p_at timestamp) RETURNS bigint
LANGUAGE plpgsql AS $$
DECLARE
    v_deposit bigint;
    v_amount numeric;
BEGIN
    SELECT id INTO v_deposit FROM deposit WHERE auction_id = p_auction AND bidder_id = p_user;
    IF v_deposit IS NULL THEN
        v_deposit := nextval('seed_id');
        SELECT ceil(starting_price * 0.10) INTO v_amount FROM auction WHERE id = p_auction;
        INSERT INTO auction_participation (auction_id, bidder_id, eligibility_status) VALUES (p_auction, p_user, 'ELIGIBLE');
        INSERT INTO deposit (id, auction_id, bidder_id, amount, status) VALUES (v_deposit, p_auction, p_user, v_amount, 'LOCKED');
        PERFORM pg_temp.tx(p_user, 'DEPOSIT_LOCK', v_amount, p_at, v_deposit);
        INSERT INTO user_event (id, user_id, auction_id, event_type, created_at) VALUES (nextval('seed_id'), p_user, p_auction, 'JOIN', p_at);
    END IF;
    RETURN v_deposit;
END $$;

-- Đặt giá: giữ đủ tiền của người dẫn đầu, hoàn tiền cho người vừa bị vượt.
CREATE FUNCTION pg_temp.place_bid(p_auction bigint, p_user bigint, p_amount numeric, p_at timestamp) RETURNS void
LANGUAGE plpgsql AS $$
DECLARE
    v_top record;
    v_deposit bigint := pg_temp.join_auction(p_auction, p_user, p_at - interval '5 minutes');
    v_hold numeric := p_amount;
BEGIN
    SELECT bidder_id, bid_amount INTO v_top FROM bid WHERE auction_id = p_auction ORDER BY bid_amount DESC LIMIT 1;
    IF v_top.bidder_id = p_user THEN
        v_hold := p_amount - v_top.bid_amount;
    END IF;
    PERFORM pg_temp.tx(p_user, 'BID_HOLD', v_hold, p_at, v_deposit);
    IF v_top.bidder_id <> p_user THEN
        PERFORM pg_temp.tx(v_top.bidder_id, 'BID_REFUND', v_top.bid_amount, p_at);
    END IF;
    INSERT INTO bid (id, auction_id, bidder_id, bid_amount, placed_at, validity_status)
    VALUES (nextval('seed_id'), p_auction, p_user, p_amount, p_at, 'VALID');
    INSERT INTO user_event (id, user_id, auction_id, event_type, created_at) VALUES (nextval('seed_id'), p_user, p_auction, 'BID', p_at);
END $$;

-- Hoàn cọc cho mọi người trừ p_keep (người thắng).
CREATE FUNCTION pg_temp.release_deposits(p_auction bigint, p_keep bigint, p_at timestamp, p_reason text) RETURNS void
LANGUAGE plpgsql AS $$
DECLARE
    d record;
BEGIN
    FOR d IN SELECT * FROM deposit WHERE auction_id = p_auction AND status = 'LOCKED' AND bidder_id IS DISTINCT FROM p_keep LOOP
        UPDATE deposit SET status = 'RELEASED' WHERE id = d.id;
        PERFORM pg_temp.tx(d.bidder_id, 'DEPOSIT_RELEASE', d.amount, p_at, d.id, NULL,
            'Hoàn tiền cọc phiên #AUC-' || p_auction || ' (' || p_reason || ')');
    END LOOP;
END $$;

CREATE FUNCTION pg_temp.notify(p_user bigint, p_type text, p_content text, p_at timestamp, p_read boolean DEFAULT false) RETURNS void
LANGUAGE sql AS $$
    INSERT INTO notification (id, recipient_id, notification_type, content, is_read, created_at)
    VALUES (nextval('seed_id'), p_user, p_type, p_content, p_read, p_at);
$$;

-- Chốt phiên có người thắng, tạo đơn; p_order khác UNPAID thì thanh toán luôn bằng ví.
CREATE FUNCTION pg_temp.close_won(p_auction bigint, p_order text, p_at timestamp) RETURNS void
LANGUAGE plpgsql AS $$
DECLARE
    v_bid record;
    v_deposit record;
    v_payment bigint;
    v_pay numeric;
BEGIN
    SELECT * INTO v_bid FROM bid WHERE auction_id = p_auction ORDER BY bid_amount DESC LIMIT 1;
    SELECT * INTO v_deposit FROM deposit WHERE auction_id = p_auction AND bidder_id = v_bid.bidder_id;
    INSERT INTO auction_result (auction_id, winning_bid_id) VALUES (p_auction, v_bid.id);
    INSERT INTO orders (id, auction_id, address_id, order_status, created_at)
    VALUES (p_auction, p_auction, CASE WHEN p_order <> 'UNPAID' THEN v_bid.bidder_id END, p_order, p_at);
    PERFORM pg_temp.release_deposits(p_auction, v_bid.bidder_id, p_at, 'phiên đã kết thúc');
    PERFORM pg_temp.notify(v_bid.bidder_id, 'AUCTION_WON', 'Chúc mừng! Bạn đã thắng phiên đấu giá #AUC-' || p_auction
        || ' với mức giá ' || v_bid.bid_amount || ' VNĐ. Vui lòng hoàn tất thanh toán đơn hàng.', p_at, p_order <> 'UNPAID');
    IF p_order <> 'UNPAID' THEN
        v_payment := nextval('seed_id');
        v_pay := v_bid.bid_amount - v_deposit.amount;
        PERFORM pg_temp.tx(v_bid.bidder_id, 'BID_REFUND', v_bid.bid_amount, p_at + interval '1 hour', v_deposit.id, NULL,
            'Tất toán tiền giữ giá của đơn hàng trúng đấu giá #' || p_auction);
        INSERT INTO payment (id, order_id, amount, payment_status, created_at) VALUES (v_payment, p_auction, v_pay, 'PAID', p_at + interval '1 hour');
        PERFORM pg_temp.tx(v_bid.bidder_id, 'ORDER_PAYMENT', v_pay, p_at + interval '1 hour', NULL, v_payment,
            'Thanh toán đơn hàng trúng đấu giá #' || p_auction, 'WALLET');
        UPDATE deposit SET status = 'APPLIED' WHERE id = v_deposit.id;
    END IF;
END $$;

-- ------------------------------------------------------------------------------------ DỮ LIỆU CHÍNH
DO $seed$
DECLARE
    -- BE lưu thời gian theo UTC.
    n timestamp := now() AT TIME ZONE 'UTC';
    v_password text := current_setting('seed.password', true);
    v_mailbox text := trim(coalesce(current_setting('seed.mailbox', true), ''));
    v_hash text;
    v_missing text;
    -- user: 900001-900014 người mua, 900021-900023 người bán, 900031 admin duyệt, 900032 admin hỗ trợ
    c_buyer constant bigint := 900000;
    c_seller constant bigint := 900020;
    c_mod constant bigint := 900031;
    c_support constant bigint := 900032;
    r record;
    u int;
    k int;
    v_bids int;
    v_group int;
    v_user bigint;
    v_start timestamp;
    v_end timestamp;
    v_status text;
    v_price numeric;
    v_id bigint;
BEGIN
    IF EXISTS (SELECT 1 FROM jhi_user WHERE id = c_buyer + 1) THEN
        RAISE NOTICE 'Dữ liệu mẫu đã có, bỏ qua phần này và chỉ thêm ảnh.';
        RETURN;
    END IF;
    IF length(coalesce(v_password, '')) < 12 THEN
        RAISE EXCEPTION 'Hãy điền seed.password (tối thiểu 12 ký tự) ở phần CẤU HÌNH.';
    END IF;
    IF v_mailbox <> '' AND v_mailbox !~ '^[^@+[:space:]]+@[^@[:space:]]+$' THEN
        RAISE EXCEPTION 'seed.mailbox không phải địa chỉ email hợp lệ (không chứa dấu +).';
    END IF;
    SELECT string_agg(DISTINCT i.category, ', ') INTO v_missing
    FROM seed_item i WHERE NOT EXISTS (SELECT 1 FROM category c WHERE c.category_name = i.category);
    IF v_missing IS NOT NULL THEN
        RAISE EXCEPTION 'Thiếu danh mục: %. Hãy tạo ở trang quản trị rồi chạy lại.', v_missing;
    END IF;
    v_hash := crypt(v_password, gen_salt('bf', 10));

    -- ---- Tài khoản, quyền, ví, địa chỉ
    INSERT INTO jhi_user (id, login, email, password_hash, first_name, last_name, full_name, activated, email_verified, account_status,
        seller_verification_status, seller_verification_revision, reputation, lang_key, birth_date, created_by, created_date, last_modified_by, last_modified_date)
    SELECT x.id, m.email, m.email, v_hash, split_part(x.full_name, ' ', 1), substr(x.full_name, strpos(x.full_name, ' ') + 1), x.full_name,
        true, true, 'ACTIVE', CASE WHEN x.tag LIKE 'seller%' THEN 'VERIFIED' ELSE 'UNVERIFIED' END, 0, '5.0', 'vi', DATE '1995-05-20',
        'sample-data', n - interval '60 days', 'sample-data', n - interval '60 days'
    FROM (VALUES
        (900001, 'buyer01', 'Nguyễn Minh An'), (900002, 'buyer02', 'Trần Quốc Bảo'), (900003, 'buyer03', 'Lê Hoàng Châu'),
        (900004, 'buyer04', 'Phạm Đức Duy'), (900005, 'buyer05', 'Võ Thanh Hà'), (900006, 'buyer06', 'Đặng Gia Huy'),
        (900007, 'buyer07', 'Bùi Ngọc Lan'), (900008, 'buyer08', 'Đỗ Thu Mai'), (900009, 'buyer09', 'Hồ Hải Nam'),
        (900010, 'buyer10', 'Ngô Bảo Ngọc'), (900011, 'buyer11', 'Dương Anh Quân'), (900012, 'buyer12', 'Lý Thảo Vy'),
        (900013, 'buyer13', 'Phan Khánh Linh'), (900014, 'buyer14', 'Trịnh Tuấn Kiệt'),
        (900021, 'seller01', 'Hoàng Văn Thành'), (900022, 'seller02', 'Vũ Công Nghệ'), (900023, 'seller03', 'Mai Thị Gốm'),
        (900031, 'moderator', 'Kiểm duyệt mẫu'), (900032, 'support', 'Hỗ trợ mẫu')
    ) x (id, tag, full_name)
    CROSS JOIN LATERAL (SELECT lower(CASE WHEN v_mailbox = '' THEN 'sample.' || x.tag || '@example.com'
        ELSE split_part(v_mailbox, '@', 1) || '+' || x.tag || '@' || split_part(v_mailbox, '@', 2) END) AS email) m;

    INSERT INTO jhi_user_authority (user_id, authority_name)
    SELECT id, 'ROLE_BIDDER' FROM jhi_user WHERE id BETWEEN 900001 AND 900023
    UNION ALL SELECT id, 'ROLE_SELLER' FROM jhi_user WHERE id BETWEEN 900021 AND 900023
    UNION ALL VALUES (c_mod, 'ROLE_AUCTION_ADMIN'), (c_support, 'ROLE_SUPPORT_ADMIN');

    INSERT INTO wallet (id, user_id, coin_balance) SELECT id, id, 0 FROM jhi_user WHERE id BETWEEN 900001 AND 900023;
    INSERT INTO address (id, user_id, address_text, is_default, created_by, created_date)
    SELECT id, id, (id - 900000) || ' Nguyễn Văn Linh, phường Hải Châu, Đà Nẵng', true, 'sample-data', n - interval '60 days'
    FROM jhi_user WHERE id BETWEEN 900001 AND 900023;

    FOR v_user IN SELECT user_id FROM wallet WHERE user_id BETWEEN 900001 AND 900023 LOOP
        PERFORM pg_temp.tx(v_user, 'TOPUP', 300000000, n - interval '50 days', NULL, NULL, 'Nạp tiền mẫu vào ví', 'SANDBOX', 'SAMPLE-' || v_user);
    END LOOP;

    -- Sở thích: buyer01-12 theo nhóm, buyer13 chỉ có sở thích, buyer14 là người mới hoàn toàn (hiện màn hình chọn sở thích).
    UPDATE jhi_user SET interests = json_build_object(
        'categoryIds', (SELECT json_agg(id ORDER BY id) FROM category WHERE category_name = ANY (
            CASE WHEN jhi_user.id <= 900006 THEN ARRAY['Đồng hồ', 'Máy ảnh & Ống kính', 'Laptop & Máy tính']
                 ELSE ARRAY['Gốm sứ', 'Tranh & Thư pháp', 'Tượng & Điêu khắc'] END)),
        'keywords', CASE WHEN jhi_user.id <= 900006 THEN 'đồng hồ cơ, máy ảnh, laptop' ELSE 'gốm thủ công, tranh sơn mài, tượng gỗ' END,
        'status', 'DONE', 'updatedAt', to_char(n, 'YYYY-MM-DD"T"HH24:MI:SS"Z"'))::text
    WHERE id BETWEEN 900001 AND 900013;

    -- ---- Sản phẩm (đúng định dạng của ProductInfoFormat)
    INSERT INTO product (id, seller_id, category_id, product_information, condition, approval_status, created_at)
    SELECT 900000 + i.no, c_seller + i.seller, c.id,
        i.name || E'\n' || concat_ws(' | ', 'Thương hiệu: ' || nullif(i.brand, ''), 'Năm sản xuất: ' || i.made, 'Xuất xứ: ' || i.origin)
            || E'\n---\n' || i.descr,
        i.condition,
        CASE i.kind WHEN 'P_PENDING' THEN 'PENDING' WHEN 'P_REJECTED' THEN 'REJECTED' WHEN 'P_SUPPLEMENT' THEN 'WAITING_SUPPLEMENT'
            WHEN 'P_DRAFT' THEN 'DRAFT' ELSE 'APPROVED' END,
        n - interval '40 days' + i.no * interval '1 hour'
    FROM seed_item i JOIN category c ON c.category_name = i.category;

    INSERT INTO product_moderation (id, product_id, admin_id, decision, note, created_at)
    SELECT nextval('seed_id'), 900000 + i.no, c_mod,
        CASE i.kind WHEN 'P_REJECTED' THEN 'REJECTED' WHEN 'P_SUPPLEMENT' THEN 'REQUEST_SUPPLEMENT' ELSE 'APPROVED' END,
        CASE i.kind WHEN 'P_REJECTED' THEN 'Chưa chứng minh được nguồn gốc chữ ký.' WHEN 'P_SUPPLEMENT' THEN 'Vui lòng bổ sung ảnh giấy kiểm định.'
            ELSE 'Thông tin đầy đủ.' END,
        n - interval '36 days'
    FROM seed_item i WHERE i.kind NOT IN ('P_PENDING', 'P_DRAFT');

    -- ---- Phiên đấu giá
    FOR r IN SELECT * FROM seed_item WHERE start_price IS NOT NULL ORDER BY no LOOP
        v_id := 900000 + r.no;
        CASE
            WHEN r.kind = 'ACTIVE' THEN
                v_status := 'ACTIVE'; v_start := n - interval '4 days'; v_end := n + (3 + (r.no * 7) % 24) * interval '1 day';
            WHEN r.kind = 'ENDING' THEN
                v_status := 'ACTIVE'; v_start := n - interval '4 days'; v_end := n + interval '45 minutes';
            WHEN r.kind = 'SCHEDULED' THEN
                v_status := 'SCHEDULED'; v_start := n + (r.no - 33) * interval '1 day'; v_end := v_start + interval '7 days';
            WHEN r.kind = 'PAUSED' THEN
                v_status := 'PAUSED'; v_start := n - interval '4 days'; v_end := n + interval '10 days';
            WHEN r.kind = 'PENDING_REVIEW' THEN
                v_status := 'PENDING_REVIEW'; v_start := n + interval '5 days'; v_end := n + interval '12 days';
            WHEN r.kind = 'AUCTION_DRAFT' THEN
                v_status := 'DRAFT'; v_start := n + interval '5 days'; v_end := n + interval '12 days';
            ELSE
                v_status := CASE WHEN r.kind = 'CANCELLED' THEN 'CANCELLED' ELSE 'FINISHED' END;
                v_start := n - (r.no - 20) * interval '1 day'; v_end := v_start + interval '5 days';
        END CASE;
        INSERT INTO auction (id, product_id, starting_price, reserve_price, bid_increment, start_at, end_at, status)
        VALUES (v_id, v_id, r.start_price, r.reserve, r.step, v_start, v_end, v_status);
        IF v_status NOT IN ('PENDING_REVIEW', 'DRAFT') THEN
            INSERT INTO auction_moderation (id, auction_id, admin_id, action_type, created_at)
            VALUES (nextval('seed_id'), v_id, c_mod, 'APPROVE', least(v_start, n) - interval '1 day');
        END IF;

        -- Lượt đặt giá: 0-5 lượt, xoay vòng trong nhóm sở thích (1-6 công nghệ, 7-12 nghệ thuật).
        CONTINUE WHEN v_status IN ('SCHEDULED', 'PENDING_REVIEW', 'DRAFT');
        v_group := CASE WHEN r.category IN ('Đồng hồ', 'Máy ảnh & Ống kính', 'Điện thoại & Máy tính bảng', 'Laptop & Máy tính', 'Âm thanh & Nhạc cụ')
            THEN 0 ELSE 6 END;
        v_bids := CASE WHEN r.kind = 'ACTIVE' THEN (r.no * 5) % 6 ELSE 3 END;
        FOR k IN 1..v_bids LOOP
            -- Phiên không ACTIVE: người thắng cố định để dễ thử (lượt cuối là buyer01/02 hoặc buyer07/08).
            v_user := c_buyer + v_group + CASE
                WHEN r.kind = 'ACTIVE' THEN 1 + (r.no + k) % 6
                WHEN k < 3 THEN 3 + k
                WHEN r.kind IN ('DELIVERY', 'DONE') THEN 2
                ELSE 1 END;
            -- buyer01, buyer07 tham gia ít phiên để danh sách gợi ý của họ còn phiên cùng sở thích.
            CONTINUE WHEN r.kind = 'ACTIVE' AND v_user IN (900001, 900007) AND r.no % 4 <> 0;
            v_price := r.start_price + (k - 1) * r.step * (1 + r.no % 3);
            PERFORM pg_temp.place_bid(v_id, v_user, v_price,
                CASE WHEN v_end > n THEN n - interval '3 days' + k * interval '9 hours' + r.no * interval '7 minutes'
                     ELSE v_start + k * interval '1 day' END);
        END LOOP;

        CASE r.kind
            WHEN 'UNPAID', 'UNPAID2' THEN PERFORM pg_temp.close_won(v_id, 'UNPAID', v_end);
            WHEN 'AWAIT' THEN PERFORM pg_temp.close_won(v_id, 'AWAITTING DELIVERY', v_end);
            WHEN 'DELIVERY' THEN PERFORM pg_temp.close_won(v_id, 'DELIVERY', v_end);
            WHEN 'REVIEWED', 'DISPUTED', 'DONE' THEN PERFORM pg_temp.close_won(v_id, 'COMPLETED', v_end);
            WHEN 'NORESERVE', 'CANCELLED' THEN
                -- Không có người thắng: hoàn tiền giữ giá và toàn bộ cọc.
                PERFORM pg_temp.tx(v_user, 'BID_REFUND', v_price, v_end);
                PERFORM pg_temp.release_deposits(v_id, NULL, v_end, CASE r.kind WHEN 'CANCELLED' THEN 'phiên đã bị hủy' ELSE 'phiên đã kết thúc' END);
                IF r.kind = 'NORESERVE' THEN
                    INSERT INTO auction_result (auction_id, winning_bid_id) VALUES (v_id, NULL);
                END IF;
            ELSE NULL;
        END CASE;
        IF r.kind IN ('CANCELLED', 'PAUSED') THEN
            v_status := CASE r.kind WHEN 'CANCELLED' THEN 'CANCEL' ELSE 'PAUSE' END;
            INSERT INTO auction_moderation (id, auction_id, admin_id, action_type, created_at) VALUES (nextval('seed_id'), v_id, c_mod, v_status, least(v_end, n));
            INSERT INTO audit_log (id, actor_id, action, action_time)
            VALUES (nextval('seed_id'), c_mod, 'AUCTION_' || v_status || '#' || v_id || ': Người bán báo sai thông tin sản phẩm.', least(v_end, n));
        END IF;
    END LOOP;

    -- ---- Giao hàng, đánh giá
    INSERT INTO shipment (id, order_id, delivery_status, updated_at)
    SELECT nextval('seed_id'), 900000 + i.no, CASE i.kind WHEN 'AWAIT' THEN 'PREPARING' WHEN 'DELIVERY' THEN 'SHIPPING' ELSE 'DELIVERED' END, n - interval '2 days'
    FROM seed_item i WHERE i.kind IN ('AWAIT', 'DELIVERY', 'REVIEWED', 'DISPUTED', 'DONE');
    INSERT INTO review (id, order_id, reviewer_id, rating, review_content, created_at)
    SELECT nextval('seed_id'), 900000 + i.no, 900001, 5, 'Máy đúng mô tả, đóng gói kỹ, giao nhanh.', n - interval '5 days' FROM seed_item i WHERE i.kind = 'REVIEWED';

    -- ---- Hành vi xem và theo dõi: hai nhóm sở thích, vài người xem chéo để gợi ý khám phá có dữ liệu
    FOR r IN SELECT * FROM seed_item WHERE kind = 'ACTIVE' ORDER BY no LOOP
        FOR u IN 1..12 LOOP
            CONTINUE WHEN NOT (
                ((u <= 6) = (r.no <= 16) AND (u + r.no) % 9 <> 0)
                OR (u IN (3, 4, 5) AND r.category = 'Trang sức')
                OR (u IN (9, 10, 11) AND r.category = 'Đồng hồ')
            );
            v_start := n - interval '3 days' - (u % 6) * interval '2 hours' + r.no * interval '4 minutes';
            INSERT INTO user_event (id, user_id, auction_id, event_type, created_at) VALUES (nextval('seed_id'), c_buyer + u, 900000 + r.no, 'VIEW', v_start);
            IF (u * 3 + r.no) % 7 = 0 THEN
                INSERT INTO watchlist (user_id, auction_id, created_at) VALUES (c_buyer + u, 900000 + r.no, v_start + interval '1 minute');
                INSERT INTO user_event (id, user_id, auction_id, event_type, created_at)
                VALUES (nextval('seed_id'), c_buyer + u, 900000 + r.no, 'WATCH', v_start + interval '1 minute');
            END IF;
        END LOOP;
    END LOOP;

    -- ---- Khiếu nại đủ 4 trạng thái, tranh chấp, hoàn tiền, báo cáo
    SELECT 900000 + i.no INTO v_id FROM seed_item i WHERE i.kind = 'DISPUTED';
    INSERT INTO complaint (id, requester_id, support_admin_id, auction_id, order_id, complaint_content, created_at) VALUES
        (900001, 900001, NULL, 900037, NULL, 'Tôi muốn hỏi thêm về giấy bảo hành của đồng hồ trước khi thanh toán.', n - interval '1 day'),
        (900002, 900002, c_support, NULL, 900039, 'Đơn hàng giao chậm hơn dự kiến, nhờ hỗ trợ kiểm tra với bên vận chuyển.', n - interval '3 days'),
        (900003, 900008, c_support, NULL, 900043, 'Khóa dây chuyền bị lỏng khi nhận hàng, đề nghị hỗ trợ.', n - interval '4 days'),
        (900004, 900007, c_support, NULL, v_id, 'Tranh bị rách góc khi nhận hàng, đề nghị hoàn tiền một phần.', n - interval '8 days');
    PERFORM pg_temp.notify(900002, 'SUPPORT_RESPONSE', '[KN-900002] Chúng tôi đã liên hệ bên vận chuyển và sẽ báo lại trong hôm nay.', n - interval '2 days');
    PERFORM pg_temp.notify(900008, 'EVIDENCE_REQUEST', '[KN-900003] Vui lòng gửi ảnh chụp phần khóa bị lỏng.', n - interval '3 days');
    PERFORM pg_temp.notify(900007, 'SUPPORT_RESPONSE', '[KN-900004] Khiếu nại được chấp nhận, hoàn một phần tiền đơn hàng.', n - interval '6 days');
    INSERT INTO dispute (id, complaint_id, support_admin_id, resolution, created_at)
    VALUES (900001, 900004, c_support, 'Người bán xác nhận lỗi đóng gói, hoàn 300.000 đồng cho người mua.', n - interval '6 days');
    INSERT INTO refund (id, payment_id, amount, status, reason, created_at)
    SELECT 900001, id, 300000, 'PENDING', 'Tranh bị rách góc khi giao hàng', n - interval '6 days' FROM payment WHERE order_id = v_id;
    INSERT INTO report (id, reporter_id, auction_id, report_content, created_at) VALUES
        (900001, 900005, 900001, 'Mô tả chưa nêu rõ tình trạng kính đồng hồ.', n - interval '1 day'),
        (900002, 900010, 900019, 'Ảnh và mô tả vết sứt chưa khớp nhau.', n - interval '2 days');
    INSERT INTO fraud_alert (id, auction_id, abnormal_behavior, created_at)
    VALUES (900001, 900005, 'Hai tài khoản liên tục trả giá qua lại trong thời gian ngắn.', n - interval '1 day');

    -- ---- Rút tiền: một yêu cầu chờ duyệt, một đã duyệt; một cảnh báo giao dịch
    FOR k IN 1..2 LOOP
        INSERT INTO withdrawal_request (id, wallet_id, amount, status, created_at, bank_name, bank_account_number, bank_account_holder, processed_at)
        VALUES (900000 + k, 900021, 5000000, CASE k WHEN 1 THEN 'PENDING' ELSE 'APPROVED' END, n - k * interval '2 days', 'Vietcombank', '0000000000',
            'HOANG VAN THANH', CASE k WHEN 2 THEN n - interval '3 days' END);
        PERFORM pg_temp.tx(900021, 'WITHDRAWAL', 5000000, n - k * interval '2 days', NULL, NULL, 'Rút tiền về Vietcombank ******0000', NULL, 'WD-' || (900000 + k));
        UPDATE wallet_transaction SET withdrawal_request_id = 900000 + k, status = CASE k WHEN 1 THEN 'PENDING' ELSE 'SUCCESS' END
        WHERE reference_code = 'WD-' || (900000 + k);
    END LOOP;
    INSERT INTO abnormal_transaction_alert (id, transaction_id, reason, status, created_at)
    SELECT 900001, id, 'Nạp số tiền lớn trong một lần', 'OPEN', n - interval '1 day' FROM wallet_transaction WHERE reference_code = 'SAMPLE-900003';
END $seed$;

-- ------------------------------------------------------------------------------------ ẢNH SẢN PHẨM
-- Dán link ảnh (tối đa 512 ký tự) vào giữa hai dấu nháy. Dòng để trống được bỏ qua.
-- Muốn một sản phẩm có nhiều ảnh thì chép thêm dòng cùng id; ảnh đầu tiên là ảnh đại diện.
-- Hai sản phẩm 900056, 900057 là bản nháp, để tải ảnh trên web và thử AI kiểm tra ảnh.
CREATE TEMP TABLE seed_image (ord serial, product_id bigint, url text) ON COMMIT DROP;
INSERT INTO seed_image (product_id, url) VALUES
    (900001, ''), -- Đồng hồ cơ Seiko Presage Cocktail Time SRPB43
    (900002, ''), -- Đồng hồ lặn Citizen Promaster NY0040
    (900003, ''), -- Đồng hồ Tissot Le Locle Powermatic 80
    (900004, ''), -- Đồng hồ Orient Bambino thế hệ 2
    (900005, ''), -- Máy ảnh không gương Sony A7 III kèm ống 28-70
    (900006, ''), -- Máy ảnh Fujifilm X-T30 II màu bạc
    (900007, ''), -- Máy ảnh phim Canon AE-1 Program
    (900008, ''), -- iPhone 13 Pro 256GB màu xanh Sierra
    (900009, ''), -- Samsung Galaxy S23 Ultra 512GB
    (900010, ''), -- iPad Air 5 chip M1 64GB
    (900011, ''), -- MacBook Pro 14 inch M1 Pro 16GB/512GB
    (900012, ''), -- Laptop ThinkPad X1 Carbon Gen 10
    (900013, ''), -- Laptop gaming ASUS ROG Zephyrus G14
    (900014, ''), -- Mâm đĩa than Technics SL-1200 MK2
    (900015, ''), -- Đàn guitar acoustic Yamaha FG800
    (900016, ''), -- Tai nghe Sony WH-1000XM5
    (900017, ''), -- Bình gốm Chu Đậu vẽ hoa sen
    (900018, ''), -- Bộ ấm trà Bát Tràng men rạn
    (900019, ''), -- Đĩa sứ men lam vẽ rồng phượng
    (900020, ''), -- Tranh sơn dầu Phố cổ Hội An
    (900021, ''), -- Tranh sơn mài Cá chép hoa sen
    (900022, ''), -- Thư pháp chữ Tâm trên giấy dó
    (900023, ''), -- Tượng gỗ hương Phật Di Lặc
    (900024, ''), -- Tượng đồng ngựa phi nước đại
    (900025, ''), -- Hộp trang sức khảm trai
    (900026, ''), -- Khăn lụa Vạn Phúc dệt hoa văn cổ
    (900027, ''), -- Vòng tay ngọc bích tự nhiên
    (900028, ''), -- Nhẫn bạc đính đá sapphire
    (900029, ''), -- Bộ tiền xu Đông Dương 1885-1945
    (900030, ''), -- Bộ tem Việt Nam thập niên 1970
    (900031, ''), -- Máy đánh chữ Olympia SM3
    (900032, ''), -- Mô hình xe Vespa cổ tỉ lệ 1:6
    (900033, ''), -- Đồng hồ Casio G-Shock GA-2100
    (900034, ''), -- Ống kính Canon RF 50mm f/1.8 STM
    (900035, ''), -- Tranh lụa Thiếu nữ bên hoa huệ
    (900036, ''), -- Máy tính để bàn Mac mini M2
    (900037, ''), -- Đồng hồ Hamilton Khaki Field Mechanical
    (900038, ''), -- Máy ảnh Nikon Z5 thân máy
    (900039, ''), -- Google Pixel 7 128GB
    (900040, ''), -- Laptop Dell XPS 13 9310
    (900041, ''), -- Lọ hoa gốm Phù Lãng men da lươn
    (900042, ''), -- Tranh khắc gỗ Đông Hồ Đám cưới chuột
    (900043, ''), -- Dây chuyền ngọc trai Phú Quốc
    (900044, ''), -- Loa JBL L100 Classic cũ
    (900045, ''), -- Tượng đá Non Nước hình sư tử
    (900046, ''), -- Bật lửa Zippo sản xuất năm 1968
    (900047, ''), -- Đồng bạc hoa xòe 1908
    (900048, ''), -- Bàn phím nhạc Casio CT-S300
    (900049, ''), -- Máy đọc sách Kindle Paperwhite 5
    (900050, ''), -- Đồng hồ quả quýt Molnija
    (900051, ''), -- Bộ chén sứ Minh Long vẽ tay
    (900052, ''), -- Máy quay hành động GoPro Hero 11
    (900053, ''), -- Giỏ mây đan thủ công Phú Vinh
    (900054, ''), -- Áo đấu có chữ ký cầu thủ
    (900055, ''); -- Lắc tay vàng 18K

INSERT INTO product_image (product_id, image_url)
SELECT v.product_id, trim(v.url)
FROM seed_image v
WHERE trim(v.url) <> ''
  AND NOT EXISTS (SELECT 1 FROM product_image i WHERE i.product_id = v.product_id AND i.image_url = trim(v.url))
ORDER BY v.ord;

COMMIT;

-- ---------------------------------------------------------------------------------------- KIỂM TRA
SELECT 'người dùng' AS muc, count(*) AS so_dong FROM jhi_user WHERE id BETWEEN 900001 AND 900099
UNION ALL SELECT 'sản phẩm', count(*) FROM product WHERE id BETWEEN 900001 AND 900099
UNION ALL SELECT 'sản phẩm có ảnh', count(DISTINCT product_id) FROM product_image WHERE product_id BETWEEN 900001 AND 900099
UNION ALL SELECT 'phiên đấu giá', count(*) FROM auction WHERE id BETWEEN 900001 AND 900099
UNION ALL SELECT 'lượt đặt giá', count(*) FROM bid WHERE auction_id BETWEEN 900001 AND 900099
UNION ALL SELECT 'đơn hàng', count(*) FROM orders WHERE id BETWEEN 900001 AND 900099
UNION ALL SELECT 'hành vi người dùng', count(*) FROM user_event WHERE auction_id BETWEEN 900001 AND 900099;
