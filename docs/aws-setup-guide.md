# Hướng dẫn dựng hạ tầng AWS cho AuctionHub (bản tối ưu chi phí)

Tài liệu này đi kèm sơ đồ [aws-infrastructure.drawio](aws-infrastructure.drawio). Làm **đúng thứ tự từ Phần 0 → Phần 20**, vì phần sau dùng tài nguyên của phần trước.

> Giá trong tài liệu là ước tính (tháng 12/2026, region Singapore). Luôn kiểm tra lại bằng [AWS Pricing Calculator](https://calculator.aws/) trước khi bật.

---

## Phần 0 – Quy ước dùng trong toàn bộ tài liệu

| Biến | Giá trị ví dụ | Ghi chú |
|---|---|---|
| Region chính | `ap-southeast-1` (Singapore) | Chọn ở góc phải trên console **trước mỗi thao tác** |
| Domain | `auctionhub.vn` | Thay bằng domain thật của bạn |
| Domain web | `auctionhub.vn`, `www.auctionhub.vn` | Trỏ về CloudFront |
| Domain origin | `origin.auctionhub.vn` | Trỏ về ALB, chỉ CloudFront dùng |
| Tiền tố tên | `ah-prod-` | Mọi tài nguyên đặt tên bắt đầu bằng tiền tố này |
| Tag bắt buộc | `Project=auctionhub`, `Env=prod` | Gắn vào mọi tài nguyên để lọc chi phí |
| `<ACCOUNT_ID>` | 12 chữ số | Xem ở góc phải trên console |

Công cụ cần trên máy:

```powershell
winget install Amazon.AWSCLI
```

```powershell
aws configure sso
```

(Docker Desktop đã có `buildx` để build image ARM64.)

---

## Phần 1 – Tài khoản, bảo mật tài khoản & kiểm soát chi phí

**Mục tiêu:** không bao giờ dùng root, có cảnh báo trước khi tốn tiền.

1. **Bảo vệ root**
   - Đăng nhập root → góc phải chọn tên tài khoản → **Security credentials** → **Assign MFA device** → chọn *Authenticator app* hoặc *Passkey*.
   - Không tạo access key cho root.
2. **Tạo user quản trị (IAM Identity Center)**
   - Console → **IAM Identity Center** → **Enable** (chọn region `ap-southeast-1`).
   - **Users** → **Add user** → nhập email của bạn.
   - **Permission sets** → **Create** → *Predefined* → `AdministratorAccess` → session 8h.
   - **AWS accounts** → chọn tài khoản → **Assign users or groups** → gán user + permission set vừa tạo.
   - Từ đây đăng nhập bằng link *AWS access portal*, **không dùng root nữa**.
3. **Budgets** (2 budget đầu tiên miễn phí)
   - **Billing and Cost Management** → **Budgets** → **Create budget** → *Customize* → *Cost budget*.
   - Monthly, số tiền `100` USD.
   - Alert 1: **Actual** > 80%. Alert 2: **Forecasted** > 100%. Gửi về email của bạn.
4. **Cost Anomaly Detection** (miễn phí)
   - **Billing** → **Cost Anomaly Detection** → **Create monitor** → *AWS services* → ngưỡng cảnh báo `$10` → email.
5. **Bật cost allocation tag**
   - **Billing** → **Cost allocation tags** → tìm `Project`, `Env` → **Activate** (sau khi đã có tài nguyên gắn tag, có thể mất 24h mới hiện).
6. **Free tier alerts**: **Billing preferences** → bật *Receive Free Tier usage alerts*.

---

## Phần 2 – Route 53 & chứng chỉ TLS (ACM)

### 2.1 Hosted zone (≈ 0,50 USD/tháng)

1. **Route 53** → **Hosted zones** → **Create hosted zone** → Domain `auctionhub.vn`, *Public hosted zone*.
2. Mở zone vừa tạo, copy 4 bản ghi **NS**.
3. Nếu mua domain ở nhà đăng ký khác (Mắt Bão, PA Việt Nam, Namecheap…): vào trang quản lý domain → **đổi nameserver** sang 4 NS trên. Chờ 15 phút – vài giờ.
4. Kiểm tra:

```powershell
nslookup -type=NS auctionhub.vn
```

### 2.2 Hai chứng chỉ ACM (miễn phí)

CloudFront **chỉ** dùng chứng chỉ ở `us-east-1`; ALB dùng chứng chỉ cùng region với nó.

| Chứng chỉ | Region | Tên miền |
|---|---|---|
| Cho CloudFront | **us-east-1 (N. Virginia)** | `auctionhub.vn`, `*.auctionhub.vn` |
| Cho ALB | **ap-southeast-1** | `origin.auctionhub.vn` |

Cách làm (lặp lại 2 lần, đổi region):

1. **Certificate Manager** → **Request** → *Request a public certificate*.
2. Nhập tên miền theo bảng → *DNS validation* → *RSA 2048* → **Request**.
3. Mở chứng chỉ → **Create records in Route 53** → **Create records**.
4. Chờ trạng thái **Issued** (thường < 10 phút).

---

## Phần 3 – VPC (mạng)

**Mục tiêu:** 2 AZ, 2 public subnet, 4 private subnet (2 cho app, 2 cho data), **không NAT Gateway**, có S3 Gateway Endpoint.

1. **VPC** → **Create VPC** → chọn **VPC and more**.
2. Điền:
   - Name tag auto-generation: `ah-prod`
   - IPv4 CIDR: `10.0.0.0/16`, không IPv6
   - Number of AZs: **2** (ap-southeast-1a, ap-southeast-1b)
   - Number of public subnets: **2**
   - Number of private subnets: **4**
   - Customize subnets CIDR:
     - public: `10.0.0.0/24`, `10.0.1.0/24`
     - private: `10.0.10.0/24`, `10.0.11.0/24` (**app**) · `10.0.20.0/24`, `10.0.21.0/24` (**data**)
   - **NAT gateways: None** ← quan trọng, tiết kiệm ~45 USD/tháng
   - **VPC endpoints: S3 Gateway** (miễn phí)
   - DNS hostnames + DNS resolution: **bật**
3. **Create VPC**.
4. Đổi tên subnet cho dễ nhận biết (**Subnets** → chọn → **Edit** tên):
   - `ah-prod-public-a`, `ah-prod-public-b`
   - `ah-prod-app-a`, `ah-prod-app-b` (10.0.10/24, 10.0.11/24)
   - `ah-prod-data-a`, `ah-prod-data-b` (10.0.20/24, 10.0.21/24)
5. **Route tables**: wizard tạo 1 bảng public + 1 bảng/private subnet. Việc cần làm:
   - Tạo bảng `ah-prod-rt-app` → **Subnet associations**: gán `app-a`, `app-b`. (Route ra Internet sẽ thêm ở Phần 5.)
   - Tạo bảng `ah-prod-rt-data` → gán `data-a`, `data-b`. **Không bao giờ thêm route 0.0.0.0/0 vào bảng này.**
   - Vào **Endpoints** → endpoint S3 → **Manage route tables** → tick `rt-app` (để ECS đọc/ghi S3 qua endpoint miễn phí).
   - Xóa các route table thừa wizard tạo ra (sau khi đã gỡ gán).
6. **Tắt tự gán public IPv4** cho private subnet (mặc định đã tắt) – kiểm tra *Auto-assign public IPv4* = No ở 4 subnet private.

---

## Phần 4 – Security Groups (tường lửa theo lớp)

**VPC** → **Security groups** → **Create** (chọn VPC `ah-prod-vpc`). Tạo theo thứ tự:

| Tên | Inbound | Nguồn | Dùng cho |
|---|---|---|---|
| `ah-prod-sg-alb` | HTTPS 443 | **Prefix list** `com.amazonaws.global.cloudfront.origin-facing` | ALB – chỉ CloudFront gọi được |
| `ah-prod-sg-app` | TCP 8080 | `ah-prod-sg-alb` | Task ECS (Spring Boot) |
| `ah-prod-sg-db` | TCP 5432 | `ah-prod-sg-app` | RDS |
| `ah-prod-sg-cache` | TCP 6379-6380 | `ah-prod-sg-app` | ElastiCache Valkey |
| `ah-prod-sg-nat` | All traffic | `10.0.10.0/24`, `10.0.11.0/24` | NAT instance |

- Outbound: để mặc định *All traffic → 0.0.0.0/0*.
- Prefix list CloudFront tính ~55 rule trong quota 60 rule/SG – **đừng thêm rule khác** vào `sg-alb`.
- Không mở port 22 ở đâu cả: vào máy bằng **SSM Session Manager**.

---

## Phần 5 – NAT instance (fck-nat) thay NAT Gateway

**Vì sao:** task ECS ở private subnet cần ra Internet để pull image từ ECR, gửi mail SES, gọi Lambda, gọi cổng thanh toán. NAT Gateway ≈ 45 USD/tháng; fck-nat trên `t4g.nano` ≈ 3 USD + 3,65 USD IPv4.

1. **EC2** → **AMIs** → bộ lọc *Public images* → tìm `fck-nat-al2023` → chọn bản **arm64** mới nhất, owner `568608671756` (owner chính thức của dự án fck-nat – đối chiếu với README của fck-nat trên GitHub trước khi dùng).
2. **Launch instance from AMI**:
   - Name: `ah-prod-nat`
   - Instance type: `t4g.nano`
   - Key pair: *Proceed without key pair*
   - Network: subnet `ah-prod-public-a`, **Auto-assign public IP: Enable**, SG `ah-prod-sg-nat`
   - Advanced → IAM instance profile: (tạo ở Phần 11, có thể gán sau) `ah-prod-ec2-ssm`
3. Sau khi chạy: chọn instance → **Actions** → **Networking** → **Change source/destination check** → **Stop** (bắt buộc với NAT).
4. **Route tables** → `ah-prod-rt-app` → **Edit routes** → thêm `0.0.0.0/0` → Target **Instance** → `ah-prod-nat`.
5. (Tùy chọn HA, +0 USD) Đặt NAT trong một Auto Scaling Group min=max=1 kèm ENI cố định theo hướng dẫn của fck-nat để tự phục hồi khi instance chết.

> Kiểm tra ở Phần 14: task ECS pull được image ⇒ NAT hoạt động.

---

## Phần 6 – S3 (frontend + ảnh)

### 6.1 Bucket frontend

1. **S3** → **Create bucket** → `ah-prod-frontend-<ACCOUNT_ID>` → region ap-southeast-1.
2. **Block all public access: BẬT** (CloudFront đọc qua OAC, không cần public).
3. Encryption: SSE-S3. Versioning: Enable (để rollback bản build).
4. Lifecycle rule: *Delete noncurrent versions after 30 days*.

### 6.2 Bucket media (ảnh sản phẩm)

1. Tạo bucket `ah-prod-media-<ACCOUNT_ID>`, **Block all public access: BẬT**, SSE-S3, versioning: Disable.
2. **Quy ước key**: mọi ảnh lưu dưới prefix `media/` (ví dụ `media/auctions/123/abc.jpg`) để khớp behavior `/media/*` của CloudFront.
3. **Management** → **Lifecycle rules**:
   - Rule 1: Transition current versions → **Intelligent-Tiering** sau 0 ngày.
   - Rule 2: **Delete incomplete multipart uploads** sau 7 ngày.
   - Rule 3 (prefix `tmp/`): expire sau 1 ngày – dùng cho ảnh upload xong nhưng bị AI từ chối/không gắn với phiên đấu giá.
4. **Permissions** → **CORS** (cho phép trình duyệt PUT trực tiếp bằng presigned URL):

```json
[
  {
    "AllowedOrigins": ["https://auctionhub.vn", "https://www.auctionhub.vn"],
    "AllowedMethods": ["PUT", "GET"],
    "AllowedHeaders": ["*"],
    "ExposeHeaders": ["ETag"],
    "MaxAgeSeconds": 3000
  }
]
```

Bucket policy cho CloudFront sẽ dán ở Phần 16.

---

## Phần 7 – ECR (kho image)

1. **ECR** → **Private registry** → **Create repository**, tạo 3 repo (*Image tag mutability: Immutable*, *Scan on push: bật* – basic scan miễn phí):
   - `auctionhub/api`
   - `auctionhub/ai-image`
   - `auctionhub/ai-recommend`
2. Mỗi repo → **Lifecycle policy** → rule: *Image count more than 5 → expire* (giữ chi phí lưu trữ gần 0).
3. Push image đầu tiên của backend (**ARM64** vì chạy Graviton):

```powershell
aws ecr get-login-password --region ap-southeast-1 | docker login --username AWS --password-stdin <ACCOUNT_ID>.dkr.ecr.ap-southeast-1.amazonaws.com
```

```powershell
docker buildx build --platform linux/arm64 -t <ACCOUNT_ID>.dkr.ecr.ap-southeast-1.amazonaws.com/auctionhub/api:v1 --push D:\DATN\be-auction-platform
```

> Build Maven qua giả lập ARM trên Windows khá chậm (10–20 phút). Về lâu dài để GitHub Actions build trên runner `ubuntu-24.04-arm` (Phần 18).
>
> Trong `be-auction-platform/Dockerfile` nên đổi `SPRING_PROFILES_ACTIVE=prod,api-docs` thành `prod` để không lộ Swagger trên production.

---

## Phần 8 – RDS PostgreSQL

1. **RDS** → **Subnet groups** → **Create**: tên `ah-prod-db-subnets`, VPC `ah-prod-vpc`, chọn 2 subnet **data** (10.0.20/24, 10.0.21/24).
2. **Databases** → **Create database** → *Standard create*:
   - Engine: **PostgreSQL**, phiên bản 17.x mới nhất
   - Templates: **Free tier** (nếu còn) hoặc **Dev/Test** – *không* chọn Production (nó bật Multi-AZ, gấp đôi giá)
   - Availability: **Single-AZ DB instance**
   - DB instance identifier: `ah-prod-postgres`
   - Master username: `auctionadmin`
   - Credentials management: **Self managed** (tránh 0,40 USD/tháng của Secrets Manager) → tạo mật khẩu mạnh, lưu vào SSM ở Phần 10
   - Instance class: **Burstable → db.t4g.micro**
   - Storage: **gp3, 20 GiB**, *Storage autoscaling* bật, max 50 GiB
   - Connectivity: VPC `ah-prod-vpc`, subnet group `ah-prod-db-subnets`, **Public access: No**, SG `ah-prod-sg-db` (bỏ `default`)
   - Database authentication: Password
   - Monitoring: tắt Enhanced Monitoring (tốn tiền); giữ Database Insights ở mức Standard/miễn phí
   - Additional configuration:
     - Initial database name: `auctionSystem`
     - Backup retention: **7 days**
     - Encryption: **bật** (key `aws/rds`)
     - Log exports: tick `postgresql` (log vào CloudWatch, nhớ đặt retention ở Phần 19)
     - Auto minor version upgrade: bật
     - **Deletion protection: bật**
3. **Create database** (~10 phút). Copy **Endpoint**, ví dụ `ah-prod-postgres.xxxx.ap-southeast-1.rds.amazonaws.com`.
4. JDBC URL dùng cho backend:
   `jdbc:postgresql://<endpoint>:5432/auctionSystem?sslmode=require`

Liquibase của backend sẽ tự tạo schema ở lần chạy đầu (`liquibase.contexts: prod`).

---

## Phần 9 – ElastiCache Serverless for Valkey

1. **ElastiCache** → **Valkey caches** → **Create Valkey cache** → **Serverless** → *New cache*.
2. Name: `ah-prod-valkey`, engine Valkey bản mới nhất.
3. **Default settings → Customize**:
   - VPC `ah-prod-vpc`, subnets: 2 subnet **data**
   - Security group: `ah-prod-sg-cache`
   - **Usage limits** (chốt trần chi phí): Maximum data storage **1 GB**, Maximum ECPU/second **5000**
   - Encryption in transit: luôn bật (serverless bắt buộc TLS)
   - Snapshot: 1 ngày giữ lại (đủ cho cache)
4. **Create**. Copy **Endpoint**, ví dụ `ah-prod-valkey-xxxx.serverless.apse1.cache.amazonaws.com:6379`.
5. Cấu hình backend (JHipster + Redisson đã hỗ trợ cluster):
   - `JHIPSTER_CACHE_REDIS_SERVER=rediss://<endpoint>:6379` (**rediss** = TLS)
   - `JHIPSTER_CACHE_REDIS_CLUSTER=true` (serverless chạy ở cluster mode)

---

## Phần 10 – SSM Parameter Store (bí mật cấu hình)

**Systems Manager** → **Parameter Store** → **Create parameter**. Tier **Standard** (miễn phí), Type **SecureString**, KMS key `alias/aws/ssm`.

| Tên tham số | Giá trị |
|---|---|
| `/auctionhub/prod/DB_URL` | `jdbc:postgresql://<rds-endpoint>:5432/auctionSystem?sslmode=require` (String cũng được) |
| `/auctionhub/prod/DB_USERNAME` | `auctionadmin` |
| `/auctionhub/prod/DB_PASSWORD` | mật khẩu RDS |
| `/auctionhub/prod/REDIS_URL` | `rediss://<valkey-endpoint>:6379` |
| `/auctionhub/prod/JWT_BASE64_SECRET` | sinh mới: `openssl rand -base64 64` (**không** dùng giá trị trong `application-secret-samples.yml`) |
| `/auctionhub/prod/MAIL_USERNAME` | SMTP username SES (Phần 17) |
| `/auctionhub/prod/MAIL_PASSWORD` | SMTP password SES (Phần 17) |
| `/auctionhub/prod/ORIGIN_VERIFY_SECRET` | chuỗi ngẫu nhiên 32+ ký tự – header bí mật CloudFront → ALB |
| Các khóa cổng thanh toán | theo backend đang dùng |

---

## Phần 11 – IAM roles

**IAM** → **Roles** → **Create role**.

| Role | Trusted entity | Quyền gắn | Dùng cho |
|---|---|---|---|
| `ah-prod-ecs-instance` | AWS service → **EC2** | `AmazonEC2ContainerServiceforEC2Role`, `AmazonSSMManagedInstanceCore` | Máy EC2 trong cluster ECS (tạo kèm *instance profile* cùng tên) |
| `ah-prod-ec2-ssm` | EC2 | `AmazonSSMManagedInstanceCore` | NAT instance (vào máy bằng Session Manager) |
| `ah-prod-ecs-task-execution` | AWS service → **Elastic Container Service Task** | `AmazonECSTaskExecutionRolePolicy` + inline policy *đọc SSM* (bên dưới) | ECS agent pull image, đọc secret, ghi log |
| `ah-prod-api-task` | Elastic Container Service Task | inline policy *quyền ứng dụng* (bên dưới) | Code Spring Boot gọi S3, Lambda, SES |
| `ah-prod-lambda-ai` | Lambda | `AWSLambdaBasicExecutionRole` | Lambda AI ghi log |
| `ah-prod-github-deploy` | Web identity (Phần 18) | inline policy deploy | GitHub Actions |

Inline policy cho `ah-prod-ecs-task-execution` (đọc secret):

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Action": ["ssm:GetParameters", "ssm:GetParameter"],
      "Resource": "arn:aws:ssm:ap-southeast-1:<ACCOUNT_ID>:parameter/auctionhub/prod/*"
    },
    {
      "Effect": "Allow",
      "Action": "kms:Decrypt",
      "Resource": "*",
      "Condition": { "StringEquals": { "kms:ViaService": "ssm.ap-southeast-1.amazonaws.com" } }
    }
  ]
}
```

Inline policy cho `ah-prod-api-task` (least-privilege – chỉ đúng tài nguyên cần):

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Sid": "MediaBucket",
      "Effect": "Allow",
      "Action": ["s3:PutObject", "s3:GetObject", "s3:DeleteObject"],
      "Resource": "arn:aws:s3:::ah-prod-media-<ACCOUNT_ID>/*"
    },
    {
      "Sid": "InvokeAiLambdas",
      "Effect": "Allow",
      "Action": ["lambda:InvokeFunctionUrl", "lambda:InvokeFunction"],
      "Resource": [
        "arn:aws:lambda:ap-southeast-1:<ACCOUNT_ID>:function:ah-prod-ai-image",
        "arn:aws:lambda:ap-southeast-1:<ACCOUNT_ID>:function:ah-prod-ai-recommend"
      ]
    }
  ]
}
```

---

## Phần 12 – Application Load Balancer

### 12.1 Target group

**EC2** → **Target groups** → **Create**:

- Target type: **IP addresses** (vì task dùng network mode `awsvpc`)
- Name `ah-prod-tg-api`, Protocol **HTTP**, port **8080**, VPC `ah-prod-vpc`
- Health check: path **`/management/health/readiness`**, success code `200`, interval 15s, healthy 2, unhealthy 3
- Không đăng ký target thủ công (ECS tự đăng ký) → **Create**
- Sau khi tạo → **Attributes** → **Deregistration delay: 30s** (deploy nhanh hơn). Stickiness: **tắt** (FE dùng WebSocket thuần, không dùng SockJS).

### 12.2 Load balancer

**Load balancers** → **Create** → **Application Load Balancer**:

- Name `ah-prod-alb`, **Internet-facing**, IPv4
- VPC `ah-prod-vpc`, subnets: `public-a`, `public-b`
- Security group: **chỉ** `ah-prod-sg-alb`
- Listener: **HTTPS 443**, default action tạm forward `ah-prod-tg-api`
- Certificate: chứng chỉ ACM `origin.auctionhub.vn` (ap-southeast-1)
- Security policy: `ELBSecurityPolicy-TLS13-1-2-2021-06`

Sau khi tạo:

1. **Attributes** → **Idle timeout: 300s** (giữ kết nối WebSocket; STOMP heartbeat giữ sống bên trong).
2. **Listeners** → HTTPS:443 → **Rules**:
   - Rule ưu tiên 1: *IF* **HTTP header** `X-Origin-Verify` = `<giá trị ORIGIN_VERIFY_SECRET>` *THEN* forward `ah-prod-tg-api`.
   - **Default rule**: sửa thành **Return fixed response 403**.
   ⇒ Kể cả ai đó biết IP của ALB cũng không gọi được, chỉ CloudFront (có header bí mật) mới qua.
3. **Route 53** → zone → **Create record** `origin.auctionhub.vn` → *Alias* → *Application Load Balancer* → ap-southeast-1 → `ah-prod-alb`.

---

## Phần 13 – ECS cluster trên EC2 Graviton (On-Demand + Spot)

### 13.1 Tạo cluster rỗng

**ECS** → **Clusters** → **Create cluster** → name `ah-prod-cluster` → Infrastructure: **bỏ tick** AWS Fargate, **không** tạo EC2 ở đây (ta tạo ASG riêng để có mixed Spot) → Monitoring: **tắt Container Insights** (tốn phí) → **Create**.

### 13.2 Launch template

**EC2** → **Launch templates** → **Create**:

- Name `ah-prod-ecs-lt`
- AMI: dán SSM parameter để luôn dùng ECS-optimized AL2023 ARM mới nhất. Trong ô tìm AMI chọn *Specify custom value* → `resolve:ssm:/aws/service/ecs/optimized-ami/amazon-linux-2023/arm64/recommended/image_id`
- Instance type: **không chọn** (để ASG quyết định)
- Key pair: không
- Network: không chọn subnet; Security group `ah-prod-sg-app`
- Storage: 30 GiB **gp3**, encrypted
- Advanced:
  - IAM instance profile: `ah-prod-ecs-instance`
  - Metadata: IMDSv2 **Required**, hop limit **2**
  - **User data**:

```bash
#!/bin/bash
cat >> /etc/ecs/ecs.config <<'EOF'
ECS_CLUSTER=ah-prod-cluster
ECS_ENABLE_SPOT_INSTANCE_DRAINING=true
ECS_CONTAINER_STOP_TIMEOUT=30s
ECS_ENABLE_TASK_IAM_ROLE=true
EOF
```

### 13.3 Auto Scaling Group mixed instances

**EC2** → **Auto Scaling groups** → **Create**:

1. Name `ah-prod-ecs-asg`, launch template `ah-prod-ecs-lt` (Latest).
2. **Instance type requirements** → *Override launch template* → **Manually add instance types**: `t4g.small`, `t4g.medium`, `m7g.medium`, `c7g.medium`.
3. **Instance purchase options**:
   - On-Demand base capacity: **1**
   - On-Demand percentage above base: **0%** (mọi máy thêm đều là Spot)
   - Allocation strategy Spot: **Price capacity optimized**
   - **Capacity rebalancing: bật**
4. Network: VPC `ah-prod-vpc`, subnets **app-a, app-b**.
5. Load balancing: **No load balancer** (ECS tự gắn task vào target group).
6. Group size: Desired **1**, Min **1**, Max **4**. Scaling policy: **None** (ECS Capacity Provider điều khiển).
7. **Enable instance scale-in protection: bật** (yêu cầu của managed termination protection).
8. Tags: `Project=auctionhub`, `Env=prod` (tick *propagate to instances*).

### 13.4 Capacity provider

**ECS** → cluster `ah-prod-cluster` → tab **Infrastructure** → **Capacity providers** → **Create**:

- Name `ah-prod-cp`, ASG `ah-prod-ecs-asg`
- **Managed scaling: bật**, target capacity **100%**
- **Managed termination protection: bật**

Sau đó **Update cluster** → *Default capacity provider strategy*: `ah-prod-cp`, weight 1.

Kiểm tra: tab **Infrastructure** phải thấy 1 container instance *ACTIVE* sau vài phút.

---

## Phần 14 – ECS task definition, service & auto scaling

### 14.1 Log group

**CloudWatch** → **Log groups** → **Create** `/ecs/ah-prod-api`, retention **14 days**.

### 14.2 Task definition

**ECS** → **Task definitions** → **Create new (JSON)**:

```json
{
  "family": "ah-prod-api",
  "requiresCompatibilities": ["EC2"],
  "networkMode": "awsvpc",
  "runtimePlatform": { "cpuArchitecture": "ARM64", "operatingSystemFamily": "LINUX" },
  "executionRoleArn": "arn:aws:iam::<ACCOUNT_ID>:role/ah-prod-ecs-task-execution",
  "taskRoleArn": "arn:aws:iam::<ACCOUNT_ID>:role/ah-prod-api-task",
  "containerDefinitions": [
    {
      "name": "api",
      "image": "<ACCOUNT_ID>.dkr.ecr.ap-southeast-1.amazonaws.com/auctionhub/api:v1",
      "essential": true,
      "cpu": 1024,
      "memory": 1600,
      "memoryReservation": 1200,
      "portMappings": [{ "containerPort": 8080, "protocol": "tcp" }],
      "environment": [
        { "name": "SPRING_PROFILES_ACTIVE", "value": "prod" },
        { "name": "JAVA_TOOL_OPTIONS", "value": "-XX:MaxRAMPercentage=70 -XX:+ExitOnOutOfMemoryError" },
        { "name": "SERVER_FORWARD_HEADERS_STRATEGY", "value": "framework" },
        { "name": "JHIPSTER_CACHE_REDIS_CLUSTER", "value": "true" },
        { "name": "JHIPSTER_MAIL_BASE_URL", "value": "https://auctionhub.vn" },
        { "name": "SPRING_MAIL_HOST", "value": "email-smtp.ap-southeast-1.amazonaws.com" },
        { "name": "SPRING_MAIL_PORT", "value": "587" },
        { "name": "SPRING_MAIL_PROPERTIES_MAIL_SMTP_AUTH", "value": "true" },
        { "name": "SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_ENABLE", "value": "true" },
        { "name": "AI_IMAGE_CHECK_ENABLED", "value": "true" },
        { "name": "AI_IMAGE_SERVICE_URL", "value": "<Function URL của ah-prod-ai-image – Phần 15>" },
        { "name": "AI_RECOMMEND_ENABLED", "value": "false" },
        { "name": "PAYMENT_SANDBOX_ENABLED", "value": "false" }
      ],
      "secrets": [
        { "name": "SPRING_DATASOURCE_URL", "valueFrom": "arn:aws:ssm:ap-southeast-1:<ACCOUNT_ID>:parameter/auctionhub/prod/DB_URL" },
        { "name": "SPRING_DATASOURCE_USERNAME", "valueFrom": "arn:aws:ssm:ap-southeast-1:<ACCOUNT_ID>:parameter/auctionhub/prod/DB_USERNAME" },
        { "name": "SPRING_DATASOURCE_PASSWORD", "valueFrom": "arn:aws:ssm:ap-southeast-1:<ACCOUNT_ID>:parameter/auctionhub/prod/DB_PASSWORD" },
        { "name": "SPRING_LIQUIBASE_URL", "valueFrom": "arn:aws:ssm:ap-southeast-1:<ACCOUNT_ID>:parameter/auctionhub/prod/DB_URL" },
        { "name": "JHIPSTER_CACHE_REDIS_SERVER", "valueFrom": "arn:aws:ssm:ap-southeast-1:<ACCOUNT_ID>:parameter/auctionhub/prod/REDIS_URL" },
        { "name": "JHIPSTER_SECURITY_AUTHENTICATION_JWT_BASE64_SECRET", "valueFrom": "arn:aws:ssm:ap-southeast-1:<ACCOUNT_ID>:parameter/auctionhub/prod/JWT_BASE64_SECRET" },
        { "name": "SPRING_MAIL_USERNAME", "valueFrom": "arn:aws:ssm:ap-southeast-1:<ACCOUNT_ID>:parameter/auctionhub/prod/MAIL_USERNAME" },
        { "name": "SPRING_MAIL_PASSWORD", "valueFrom": "arn:aws:ssm:ap-southeast-1:<ACCOUNT_ID>:parameter/auctionhub/prod/MAIL_PASSWORD" }
      ],
      "logConfiguration": {
        "logDriver": "awslogs",
        "options": {
          "awslogs-group": "/ecs/ah-prod-api",
          "awslogs-region": "ap-southeast-1",
          "awslogs-stream-prefix": "api"
        }
      },
      "stopTimeout": 30
    }
  ]
}
```

Ghi chú:

- `t4g.small` (2 GB RAM) chứa được 1 task 1600 MB. Khi ASG lấy `t4g.medium`/`m7g.medium` (4 GB) sẽ chứa 2 task.
- Với `awsvpc` mỗi task chiếm 1 ENI; `t4g.small` có 3 ENI (1 cho máy) ⇒ tối đa 2 task/máy – đủ dùng.
- Kiểm tra trong code: tên biến môi trường trên khớp với Spring relaxed binding (`spring.datasource.url` ↔ `SPRING_DATASOURCE_URL`, `jhipster.cache.redis.server` ↔ `JHIPSTER_CACHE_REDIS_SERVER`).

### 14.3 Service

Cluster → **Services** → **Create**:

- Compute options: **Capacity provider strategy** → `ah-prod-cp`
- Task definition `ah-prod-api` (latest), Service name `ah-prod-api-svc`, Desired tasks **1**
- Deployment: Rolling update, min healthy **100%**, max **200%**, **Deployment circuit breaker + rollback: bật**
- Networking: VPC `ah-prod-vpc`, subnets **app-a, app-b**, SG `ah-prod-sg-app`, **Public IP: Off**
- Load balancing: *Use an existing load balancer* `ah-prod-alb` → listener 443 → target group `ah-prod-tg-api`, container `api:8080`
- Health check grace period: **120s** (Spring Boot + Liquibase khởi động lâu)
- **Service auto scaling**: min **1**, max **4**
  - Policy 1 – Target tracking `ECSServiceAverageCPUUtilization` = **60%**
  - Policy 2 – Target tracking `ALBRequestCountPerTarget` = **1000** (chọn target group `ah-prod-tg-api`)
  - Scale-in cooldown 300s, scale-out cooldown 60s

**Luồng tự scale:** tải tăng → service tăng số task → không đủ chỗ → capacity provider báo ASG thêm máy **Spot** → task được đặt lên → đăng ký vào target group. Tải giảm thì quay ngược lại; máy On-Demand nền luôn giữ 1.

Kiểm tra: tab **Tasks** → task *RUNNING*; target group → target **healthy**; log trong `/ecs/ah-prod-api` thấy Liquibase chạy xong và `Application 'auctionSystem' is running!`.

> ⚠️ **Trước khi đặt max > 1**: phải chuyển WebSocket từ `enableSimpleBroker` sang fan-out qua Redis Pub/Sub (xem Phần 21), nếu không client ở task A sẽ không thấy giá mới đặt ở task B.

---

## Phần 15 – Lambda AI Image Check (scale-to-zero)

### 15.1 Chuẩn bị image Lambda

Cả hai service AI dùng **Lambda Web Adapter** để chạy nguyên FastAPI hiện tại mà không viết lại handler. Các file đã có sẵn trong repo `ai-image-service` (Dockerfile cũ để chạy container thường giữ nguyên):

| Service | Dockerfile | Build context lọc bởi | Model đóng gói sẵn trong image |
|---|---|---|---|
| ai-image | `Dockerfile.lambda` | `Dockerfile.lambda.dockerignore` | ONNX Xception từ `models/onnx/` (~80 MB) |
| ai-recommend | `Dockerfile.recommend.lambda` | `Dockerfile.recommend.lambda.dockerignore` | `intfloat/multilingual-e5-small`, tải lúc build, chạy offline |

- Readiness check của Web Adapter gọi `GET /health`: route này chỉ trả 200 khi model đã nạp xong.
- Filesystem của Lambda là read-only (chỉ `/tmp` ghi được), nên image recommend đặt `HF_HUB_OFFLINE=1` và `HF_HOME=/tmp/hf`.
- Thư mục `models/onnx/` **không có trong Git**: phải build trên máy đang có model.
- Hai lỗi đã gặp khi chạy thật trên Lambda arm64 (đã sửa trong Dockerfile, ghi lại để không lặp lại):
  - **ai-image:** `onnxruntime` 1.20.x crash ngay khi khởi động (`Error in cpuinfo` → `Attempt to use DefaultLogger but none has been registered`) vì Lambda không có `/sys/devices/system/cpu/possible`. `Dockerfile.lambda` cài đè `onnxruntime==1.32.0` (biến `ONNXRUNTIME_VERSION`); `requirements.txt` giữ nguyên.
  - **ai-recommend:** Lambda chạy container bằng **user thường, không phải root**. File `model.safetensors` lưu với quyền `0600` nên đọc không được, báo nhầm thành `No such file or directory`. `Dockerfile.recommend.lambda` có `chmod -R a+rX /app/models`.
  - Docker trên máy chạy bằng root và có đủ `/sys`, nên **cả hai lỗi đều không tái hiện được khi chạy thử local**. Luôn gọi thử trên Lambda thật sau khi đổi image.
- Đổi image cho function đã có: `aws lambda update-function-code --function-name <tên> --image-uri <repo>:<tag>`.

Đăng nhập ECR (token có hạn 12 giờ):

```powershell
aws ecr get-login-password --region ap-southeast-1 | docker login --username AWS --password-stdin <ACCOUNT_ID>.dkr.ecr.ap-southeast-1.amazonaws.com
```

Build & push ai-image:

```powershell
docker buildx build --platform linux/arm64 --provenance=false -f D:\DATN\ai-image-service\Dockerfile.lambda -t <ACCOUNT_ID>.dkr.ecr.ap-southeast-1.amazonaws.com/auctionhub/ai-image:v1 --push D:\DATN\ai-image-service
```

Build & push ai-recommend (cài torch dưới giả lập ARM nên lâu hơn):

```powershell
docker buildx build --platform linux/arm64 --provenance=false -f D:\DATN\ai-image-service\Dockerfile.recommend.lambda -t <ACCOUNT_ID>.dkr.ecr.ap-southeast-1.amazonaws.com/auctionhub/ai-recommend:v1 --push D:\DATN\ai-image-service
```

(`--provenance=false` vì Lambda không nhận manifest list đa nền tảng.)

### 15.2 Tạo function

**Lambda** → **Create function** → **Container image**:

- Name `ah-prod-ai-image`, image URI `auctionhub/ai-image:v1`, Architecture **arm64**
- Execution role: `ah-prod-lambda-ai`
- Sau khi tạo → **Configuration**:
  - General: Memory **2048 MB** (ONNX Xception cần RAM; RAM cao cũng = nhiều CPU hơn ⇒ chạy nhanh hơn), Timeout **30s**, Ephemeral storage 512 MB
  - **Concurrency** → Reserved concurrency **10** (chặn chi phí bùng nổ nếu bị spam)
  - **Function URL** → **Create** → Auth type **AWS_IAM** (không cho gọi công khai)
- Copy Function URL → điền vào `AI_IMAGE_SERVICE_URL` của task definition.
- **Không đặt Lambda vào VPC** (không cần, tránh phí ENI/NAT).

Lặp lại cho `ah-prod-ai-recommend` khi bật tính năng gợi ý, khác ở mấy điểm:

- Image URI `auctionhub/ai-recommend:v1`, Architecture **arm64**, role `ah-prod-lambda-ai`
- Memory **2048 MB**, Timeout **60s** (import torch + nạp model lần đầu có thể quá 10s của pha init, Lambda sẽ init lại trong lần gọi đầu)
- Reserved concurrency **5**, Function URL Auth type **AWS_IAM**
- Copy Function URL → `AI_RECOMMEND_SERVICE_URL` của task definition, đặt `AI_RECOMMEND_ENABLED=true`

> Backend phải ký request bằng **SigV4** (service `lambda`) khi gọi Function URL – dùng task role, không cần key. Xem Phần 21.

---

## Phần 16 – CloudFront (cửa ngõ duy nhất)

### 16.1 Tạo distribution

**CloudFront** → **Create distribution**:

1. **Pricing plan**: chọn **Free** (flat-rate; gồm WAF, chống DDoS, chứng chỉ). Đọc giới hạn của gói (số request/data mỗi tháng); khi vượt, nâng lên gói Pro hoặc chuyển *Pay-as-you-go* + bật AWS WAF *Core rule set*.
2. Origin đầu tiên: **Amazon S3** → `ah-prod-frontend-<ACCOUNT_ID>` → **Origin access control (OAC)** → *Create new OAC*.
3. Default cache behavior: Viewer protocol **Redirect HTTP to HTTPS**, GET/HEAD, cache policy **CachingOptimized**, compress bật.
4. Settings:
   - Alternate domain names: `auctionhub.vn`, `www.auctionhub.vn`
   - Custom SSL certificate: chứng chỉ **us-east-1**
   - Default root object: `index.html`
   - HTTP/2 + HTTP/3 bật, IPv6 bật
   - Price class: *Use North America, Europe, Asia, Middle East, and Africa* (nếu dùng Pay-as-you-go)
5. **Create**. Bấm **Copy policy** ở banner OAC → dán vào **Bucket policy** của bucket frontend.

### 16.2 Thêm origin

Tab **Origins** → **Create origin**:

| Origin | Domain | Cấu hình |
|---|---|---|
| `s3-media` | bucket `ah-prod-media-<ACCOUNT_ID>` | OAC (tạo OAC mới hoặc dùng chung), sau đó **Copy policy** → dán vào bucket media |
| `alb-api` | `origin.auctionhub.vn` | Protocol **HTTPS only**, TLSv1.2, **Add custom header** `X-Origin-Verify` = `<ORIGIN_VERIFY_SECRET>`, Response timeout 60s, Keep-alive 60s |

### 16.3 Behaviors (thứ tự ưu tiên từ trên xuống)

| Ưu tiên | Path | Origin | Methods | Cache policy | Origin request policy |
|---|---|---|---|---|---|
| 0 | `/api/*` | `alb-api` | **GET, HEAD, OPTIONS, PUT, POST, PATCH, DELETE** | **CachingDisabled** | **AllViewerExceptHostHeader** |
| 1 | `/ws*` | `alb-api` | GET, HEAD | **CachingDisabled** | **AllViewerExceptHostHeader** (chuyển tiếp các header `Upgrade`/`Sec-WebSocket-*`) |
| 2 | `/media/*` | `s3-media` | GET, HEAD | CachingOptimized | – |
| Default `*` | `s3-frontend` | GET, HEAD | CachingOptimized | – |

- Không tạo behavior cho `/management/*`, `/v3/api-docs*` ⇒ những đường dẫn này rơi vào S3, **không lộ ra Internet**.
- Viewer protocol tất cả: *Redirect HTTP to HTTPS*.

### 16.4 CloudFront Function cho SPA routing

Không dùng *Custom error response 404 → index.html* (nó sẽ nuốt luôn lỗi 404 của API). Thay bằng function:

**CloudFront** → **Functions** → **Create** `ah-spa-rewrite` (runtime cloudfront-js-2.0):

```javascript
function handler(event) {
  var req = event.request;
  var uri = req.uri;
  // Đường dẫn không có phần mở rộng file (vd /auctions/123) => trả index.html cho React Router
  if (!uri.includes('.', uri.lastIndexOf('/'))) {
    req.uri = '/index.html';
  }
  return req;
}
```

**Publish** → **Associate** với behavior **Default (\*)**, event *Viewer request*.

### 16.5 Header bảo mật

Default behavior → **Response headers policy** → *Managed-SecurityHeadersPolicy* (HSTS, X-Frame-Options, nosniff…).

### 16.6 DNS

**Route 53** → tạo record `auctionhub.vn` và `www.auctionhub.vn` → **A – Alias → CloudFront distribution** (và AAAA nếu bật IPv6).

### 16.7 Build & đưa frontend lên

FE chỉ có 3 biến môi trường. Khi `npm run build`, Vite đọc `.env` rồi `.env.production` (file sau ghi đè file trước). Tạo `fe-auction-platform/.env.production`:

```dotenv
VITE_APP_NAME=Đấu giá trực tuyến
VITE_APP_API_URL=/api
```

| Biến | Giá trị trên AWS | Vì sao |
|---|---|---|
| `VITE_APP_API_URL` | `/api` (đường dẫn tương đối, **không** ghi domain) | FE và API cùng sau CloudFront, behavior `/api/*` chuyển sang ALB ⇒ không cần CORS. Chạy được với cả `auctionhub.vn` lẫn domain tạm `dxxxx.cloudfront.net` |
| WebSocket | không cần biến | `use-auction-room-ws.js` thấy URL tương đối nên tự ghép `wss://<domain đang mở>/ws`, đi qua behavior `/ws*` |
| `VITE_APP_BACKEND_URL` | không cần | Chỉ dùng cho proxy của `npm run dev`, bị bỏ qua khi build |

Chỉ khi tách backend ra domain riêng (ví dụ `https://api.auctionhub.vn`) mới đặt `VITE_APP_API_URL=https://api.auctionhub.vn/api`. Khi đó WebSocket tự thành `wss://api.auctionhub.vn/ws`, và backend phải đặt `CORS_ALLOWED_ORIGINS=https://auctionhub.vn`.

`.env*` đã nằm trong `.gitignore` của FE, nên workflow CI (Phần 18) phải tự tạo `.env.production` hoặc truyền biến trước khi build.

```powershell
cd D:\DATN\fe-auction-platform; npm ci; npm run build
```

```powershell
aws s3 sync D:\DATN\fe-auction-platform\dist s3://ah-prod-frontend --delete --cache-control "public,max-age=31536000,immutable" --exclude index.html
```

```powershell
aws s3 cp D:\DATN\fe-auction-platform\dist\index.html s3://ah-prod-frontend/index.html --cache-control "no-cache"
```

```powershell
aws cloudfront create-invalidation --distribution-id <DIST_ID> --paths "/index.html"
```

Vì frontend và API cùng domain, để trống `CORS_ALLOWED_ORIGINS` ở backend.

---

## Phần 17 – SES (email)

1. **SES** (ap-southeast-1) → **Identities** → **Create identity** → *Domain* `auctionhub.vn` → *Easy DKIM*, RSA 2048 → **Publish DNS records to Route 53** → chờ *Verified*.
2. Thêm bản ghi **DMARC** trong Route 53: TXT `_dmarc.auctionhub.vn` = `v=DMARC1; p=none; rua=mailto:<email-của-bạn>`.
3. **Account dashboard** → **Request production access** (mặc định SES ở *sandbox*, chỉ gửi được tới email đã xác minh). Ghi rõ: email giao dịch (kích hoạt tài khoản, quên mật khẩu, thông báo thắng đấu giá), có xử lý bounce.
4. **SMTP settings** → **Create SMTP credentials** → lưu username/password vào SSM (`MAIL_USERNAME`, `MAIL_PASSWORD`).
5. Địa chỉ gửi: cấu hình `jhipster.mail.from` (ví dụ `no-reply@auctionhub.vn`).

---

## Phần 18 – CI/CD với GitHub Actions + OIDC (không lưu access key)

### 18.1 Identity provider

**IAM** → **Identity providers** → **Add provider** → *OpenID Connect*:
- Provider URL `https://token.actions.githubusercontent.com`
- Audience `sts.amazonaws.com`

### 18.2 Role `ah-prod-github-deploy`

**Create role** → *Web identity* → provider trên, audience `sts.amazonaws.com`, GitHub organization/repository của bạn, branch `main`. Trust policy kết quả cần có điều kiện:

```json
"Condition": {
  "StringEquals": { "token.actions.githubusercontent.com:aud": "sts.amazonaws.com" },
  "StringLike": { "token.actions.githubusercontent.com:sub": "repo:<owner>/<repo>:ref:refs/heads/main" }
}
```

> **Repo bật immutable subject** (mặc định với repo mới của GitHub) thì `sub` có kèm ID: `repo:<owner>@<owner_id>/<repo>@<repo_id>:ref:refs/heads/main`. Dạng ngắn ở trên khi đó bị từ chối (`Not authorized to perform sts:AssumeRoleWithWebIdentity`). Xem đúng tiền tố bằng `gh api repos/<owner>/<repo>/actions/oidc/customization/sub` (trường `sub_claim_prefix`), hoặc tìm sự kiện `AssumeRoleWithWebIdentity` lỗi trong CloudTrail (trường `userIdentity.userName`). Hiện đang dùng:
> - `repo:Tuanngo-02@189496828/be-auction-platform@1468922817:ref:refs/heads/main`
> - `repo:Tuanngo-02@189496828/fe-auction-platform@1468923285:ref:refs/heads/main`

Inline policy (rút gọn – thay ARN cho đúng):

```json
{
  "Version": "2012-10-17",
  "Statement": [
    { "Effect": "Allow", "Action": "ecr:GetAuthorizationToken", "Resource": "*" },
    {
      "Effect": "Allow",
      "Action": ["ecr:BatchCheckLayerAvailability", "ecr:InitiateLayerUpload", "ecr:UploadLayerPart", "ecr:CompleteLayerUpload", "ecr:PutImage", "ecr:BatchGetImage"],
      "Resource": "arn:aws:ecr:ap-southeast-1:<ACCOUNT_ID>:repository/auctionhub/*"
    },
    {
      "Effect": "Allow",
      "Action": ["ecs:DescribeTaskDefinition", "ecs:RegisterTaskDefinition", "ecs:UpdateService", "ecs:DescribeServices"],
      "Resource": "*"
    },
    {
      "Effect": "Allow",
      "Action": "iam:PassRole",
      "Resource": ["arn:aws:iam::<ACCOUNT_ID>:role/ah-prod-ecs-task-execution", "arn:aws:iam::<ACCOUNT_ID>:role/ah-prod-api-task"]
    },
    {
      "Effect": "Allow",
      "Action": ["s3:ListBucket", "s3:PutObject", "s3:DeleteObject"],
      "Resource": ["arn:aws:s3:::ah-prod-frontend", "arn:aws:s3:::ah-prod-frontend/*"]
    },
    { "Effect": "Allow", "Action": "cloudfront:CreateInvalidation", "Resource": "arn:aws:cloudfront::<ACCOUNT_ID>:distribution/<DIST_ID>" }
  ]
}
```

### 18.3 Workflow đang dùng

Deploy AWS là job `deploy-aws` nằm trong `ci-cd.yml` của mỗi repo, chạy **sau khi job `ci` (test) qua**, chỉ khi push lên `main`:

| Repo | Runner | Các bước |
|---|---|---|
| `be-auction-platform` | `ubuntu-24.04-arm` | OIDC → ECR login → build arm64 → push `auctionhub/api:<sha>` → tải task definition **đang chạy** trên AWS → thay image → đăng ký revision mới → cập nhật service, chờ ổn định |
| `fe-auction-platform` | `ubuntu-latest` | `npm ci` → build với `VITE_APP_API_URL=/api` → OIDC → `s3 sync` + `index.html` no-cache → invalidation `/*` |

Lưu ý:
- **Không gắn `environment:` cho job deploy.** Có environment thì token OIDC mang `sub = repo:...:environment:<tên>` thay vì `ref:refs/heads/main`, nên role từ chối.
- Task definition trên AWS là nguồn chuẩn: muốn đổi biến môi trường thì tạo revision mới trên AWS (hoặc từ `docs/ecs-task-definition-api.json`), lần deploy sau CI giữ nguyên các biến đó và chỉ thay image.
- Service để `minimumHealthyPercent=100`: task mới chạy song song task cũ, nên capacity provider tạm thêm 1 EC2 rồi tự thu về. Deploy mất khoảng 10–15 phút.
- Nếu task mới lỗi, deployment circuit breaker tự quay về revision cũ và job báo đỏ.
- Hai Lambda AI chưa có CI (repo `ai-image-service` thuộc tài khoản GitHub khác): build và `aws lambda update-function-code` bằng tay như Phần 15.

Mẫu workflow tối giản ban đầu (tham khảo):

```yaml
name: deploy-api-prod
on:
  push:
    branches: [main]
permissions:
  id-token: write
  contents: read
jobs:
  deploy:
    runs-on: ubuntu-24.04-arm   # build ARM64 native, nhanh hơn giả lập
    steps:
      - uses: actions/checkout@v4
      - uses: aws-actions/configure-aws-credentials@v4
        with:
          role-to-assume: arn:aws:iam::<ACCOUNT_ID>:role/ah-prod-github-deploy
          aws-region: ap-southeast-1
      - id: ecr
        uses: aws-actions/amazon-ecr-login@v2
      - name: Build & push
        run: |
          IMAGE=${{ steps.ecr.outputs.registry }}/auctionhub/api:${{ github.sha }}
          docker build -t $IMAGE .
          docker push $IMAGE
          echo "IMAGE=$IMAGE" >> $GITHUB_ENV
      - name: Render task definition
        id: td
        run: aws ecs describe-task-definition --task-definition ah-prod-api --query taskDefinition > td.json
      - id: render
        uses: aws-actions/amazon-ecs-render-task-definition@v1
        with:
          task-definition: td.json
          container-name: api
          image: ${{ env.IMAGE }}
      - uses: aws-actions/amazon-ecs-deploy-task-definition@v2
        with:
          task-definition: ${{ steps.render.outputs.task-definition }}
          service: ah-prod-api-svc
          cluster: ah-prod-cluster
          wait-for-service-stability: true
```

Workflow frontend: `npm ci && npm run build` → 2 lệnh `aws s3 sync/cp` như Phần 16.7 → `create-invalidation /index.html`.

> Runner ARM `ubuntu-24.04-arm` miễn phí cho repo public; với repo private sẽ tính phút theo bảng giá GitHub — kiểm tra lại, nếu không dùng `ubuntu-latest` + `docker/setup-qemu-action` + `docker buildx --platform linux/arm64`.

---

## Phần 19 – Giám sát & cảnh báo

1. **Log retention** (CloudWatch → Log groups → *Edit retention*): `/ecs/ah-prod-api` 14 ngày, `/aws/lambda/ah-prod-ai-*` 7 ngày, `/aws/rds/instance/ah-prod-postgres/postgresql` 7 ngày. **Không để "Never expire".**
2. **SNS topic** `ah-prod-alerts` → subscription email của bạn → xác nhận email.
3. **CloudWatch → Alarms → Create** (10 alarm đầu miễn phí), action gửi về `ah-prod-alerts`:

| Alarm | Metric | Ngưỡng |
|---|---|---|
| API lỗi 5xx | ALB `HTTPCode_Target_5XX_Count` | > 20 trong 5 phút |
| Target không khỏe | TargetGroup `UnHealthyHostCount` | ≥ 1 trong 3 phút |
| API chậm | ALB `TargetResponseTime` p95 | > 1,5s trong 10 phút |
| RDS CPU | `CPUUtilization` | > 80% trong 15 phút |
| RDS credit (t4g burst) | `CPUCreditBalance` | < 20 |
| RDS dung lượng | `FreeStorageSpace` | < 4 GB |
| Lambda lỗi | `Errors` của `ah-prod-ai-image` | > 5 trong 5 phút |
| NAT sống | EC2 `StatusCheckFailed` của `ah-prod-nat` | ≥ 1 → action *Recover instance* |

4. **AWS Config / GuardDuty / Security Hub**: tốn phí, chưa bật ở giai đoạn này. Có thể bật **GuardDuty 30 ngày dùng thử** để rà soát rồi quyết định.
5. **Prometheus + Grafana** (máy riêng `ah-prod-monitoring`, ~17,5 USD/tháng): xem `infra/monitoring/README.md`.

---

## Phần 20 – Checklist kiểm thử end-to-end

- [ ] `https://auctionhub.vn` mở được trang chủ; F5 ở trang con (`/auctions/1`) không lỗi 404.
- [ ] `http://` tự chuyển sang `https://`.
- [ ] `https://auctionhub.vn/api/...` trả dữ liệu; đăng nhập lấy được JWT.
- [ ] `https://auctionhub.vn/management/health` **không** trả JSON health của Spring (bị chặn ở CloudFront).
- [ ] Gọi thẳng `https://origin.auctionhub.vn/api/...` (không có header bí mật) ⇒ **403**.
- [ ] Mở phòng đấu giá trên 2 trình duyệt, đặt giá ở 1 bên ⇒ bên kia cập nhật realtime (DevTools → Network → WS thấy `101 Switching Protocols`).
- [ ] Upload ảnh: PUT lên S3 thành công, ảnh hiển thị qua `https://auctionhub.vn/media/...`; ảnh AI bị từ chối.
- [ ] Email đăng ký/quên mật khẩu tới được hộp thư (không vào spam).
- [ ] Scale thử: tăng *Desired tasks* lên 2 ⇒ ASG tự thêm 1 máy **Spot**, target group có 2 target healthy; đặt giá vẫn đồng bộ giữa 2 task (sau khi làm Phần 21).
- [ ] Giả lập Spot bị thu hồi: *Terminate* máy Spot ⇒ ECS dời task, người dùng chỉ thấy WebSocket reconnect.
- [ ] RDS: **Actions → Take snapshot** thử và kiểm tra có automated backup.
- [ ] Budgets nhận email test.

---

## Phần 21 – Thay đổi code cần làm để khớp hạ tầng

| # | Thay đổi | Vị trí | Bắt buộc khi |
|---|---|---|---|
| 1 | Đổi STOMP simple broker → phát sự kiện đặt giá qua **Redis Pub/Sub (Redisson `RTopic`)**, mỗi task nghe topic rồi `convertAndSend` tới client của mình | `config/WebSocketConfig.java`, `service/BiddingService.java`, `service/AuctionLifecycleService.java` | Chạy ≥ 2 task |
| 2 | Lưu ảnh lên **S3** + API cấp **presigned PUT URL**, key dưới `media/` | file-storage service (đang dùng `./uploads` / Cloudinary) | Ngay từ đầu (đĩa EC2 không bền, không chia sẻ giữa các task) |
| 3 | ✅ **Đã làm.** Gọi Lambda Function URL có **ký SigV4** (`service/LambdaUrlSigner.java`, AWS SDK v2 `AwsV4HttpSigner`, credentials từ task role). Tự ký khi URL có dạng `*.lambda-url.<region>.on.aws`, URL khác (localhost) giữ nguyên | `AiImageCheckService`, `AiRecommendClient` | Bật AI trên AWS |
| 4 | Bỏ profile `api-docs` trong Dockerfile prod | `be-auction-platform/Dockerfile` | Nên làm |
| 5 | `Dockerfile.lambda` cho AI service | `ai-image-service/` | Phần 15 |
| 6 | Scheduler chạy trên nhiều task (đóng phiên đấu giá, refresh popularity/CF) phải có **khóa phân tán** (Redisson `RLock` hoặc ShedLock) để không chạy trùng | các `@Scheduled` trong service | Chạy ≥ 2 task |

---

## Phụ lục A – Ước tính chi phí hàng tháng (tải thấp)

| Hạng mục | USD/tháng |
|---|---|
| ALB (giờ chạy + LCU + 2 IPv4 public) | ~22–26 |
| EC2 t4g.small On-Demand + EBS 30 GB | ~18 |
| RDS db.t4g.micro + 20 GB gp3 + backup | ~20 |
| ElastiCache Serverless Valkey | ~6–10 |
| fck-nat t4g.nano + IPv4 | ~7 |
| CloudFront (gói Free), S3, Lambda, SES, Route 53, CloudWatch, ECR | ~3–10 |
| **Tổng** | **~70–95** |

Tiết kiệm thêm khi tải ổn định: **Compute Savings Plan 1 năm** cho EC2 (~-30%), **RDS Reserved Instance 1 năm** (~-30–40%).

## Phụ lục B – Lộ trình nâng cấp khi lớn lên

| Dấu hiệu | Nâng cấp |
|---|---|
| Cần SLA cao cho DB | RDS **Multi-AZ** (×2 giá DB) |
| Đọc nhiều | Thêm **read replica** |
| NAT thành điểm nghẽn/đơn điểm lỗi | fck-nat ở mỗi AZ hoặc chuyển **NAT Gateway** |
| Vượt hạn mức gói CloudFront Free | Gói **Pro** hoặc Pay-as-you-go + WAF |
| Cần hạ tầng tái lập được | Viết lại toàn bộ bằng **Terraform / AWS CDK** |
