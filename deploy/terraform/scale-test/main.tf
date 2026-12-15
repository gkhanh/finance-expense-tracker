# The stack of the scale test (docs/learn/scaling.md): load balancer, several app servers, managed
# Postgres. For one afternoon: roughly 1 to 2 USD an hour (an estimate). Destroy it the same day.
#
#   internal load balancer ─► 2..4 app servers (Nginx + the three services) ─► RDS Postgres
#                                                                           └► data server (Kafka, Redis)
#   k6 server ─────────────►
#
# Nothing here is reachable from the internet. Simplified on purpose, because the data is worthless: one
# Kafka broker, no TLS inside, no backups. Never put customers on it.
terraform {
  required_version = ">= 1.11"
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }
}

provider "aws" {
  region = var.region
  default_tags {
    tags = { Project = "finance-tracker", Stack = "scale-test" }
  }
}

data "aws_caller_identity" "current" {}

data "aws_availability_zones" "available" {
  state = "available"
}

data "aws_ssm_parameter" "ami" {
  name = "/aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-x86_64"
}

locals {
  # Created before with: SSM_PATH=/finance-tracker/scale deploy/scripts/store-secrets.sh
  ssm_path = "/finance-tracker/scale"
  bootstrap = templatefile("${path.module}/bootstrap.sh.tftpl", {
    region     = var.region
    repository = var.github_repository
    commit     = var.commit
    ssm_path   = local.ssm_path
  })
}

# ---------------- Network: two zones, because the balancer and RDS ask for two ----------------

resource "aws_vpc" "main" {
  cidr_block           = "10.30.0.0/16"
  enable_dns_hostnames = true
  tags                 = { Name = "finance-tracker-scale" }
}

resource "aws_internet_gateway" "main" {
  vpc_id = aws_vpc.main.id
}

# Public subnets, so the servers can load images without a NAT gateway (extra cost). The security
# groups let nobody in.
resource "aws_subnet" "public" {
  count                   = 2
  vpc_id                  = aws_vpc.main.id
  availability_zone       = data.aws_availability_zones.available.names[count.index]
  cidr_block              = cidrsubnet(aws_vpc.main.cidr_block, 8, count.index)
  map_public_ip_on_launch = true
}

resource "aws_route_table" "public" {
  vpc_id = aws_vpc.main.id
  route {
    cidr_block = "0.0.0.0/0"
    gateway_id = aws_internet_gateway.main.id
  }
}

resource "aws_route_table_association" "public" {
  count          = 2
  subnet_id      = aws_subnet.public[count.index].id
  route_table_id = aws_route_table.public.id
}

# One group for everything: its members reach each other, the outside reaches nothing.
resource "aws_security_group" "stack" {
  name        = "finance-tracker-scale"
  description = "Members talk to each other, everything out, nothing in"
  vpc_id      = aws_vpc.main.id

  ingress {
    from_port = 0
    to_port   = 0
    protocol  = "-1"
    self      = true
  }
  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }
}

# ---------------- Postgres ----------------

resource "aws_db_subnet_group" "main" {
  name       = "finance-tracker-scale"
  subnet_ids = aws_subnet.public[*].id
}

# "ephemeral" and "password_wo": the password is never written to the Terraform state.
ephemeral "aws_ssm_parameter" "db_password" {
  arn = "arn:aws:ssm:${var.region}:${data.aws_caller_identity.current.account_id}:parameter${local.ssm_path}/POSTGRES_SUPERUSER_PASSWORD"
}

resource "aws_db_instance" "main" {
  identifier             = "finance-tracker-scale"
  engine                 = "postgres"
  engine_version         = "16"
  instance_class         = var.db_instance_class
  allocated_storage      = 100
  storage_type           = "gp3"
  storage_encrypted      = true
  username               = "postgres"
  password_wo            = ephemeral.aws_ssm_parameter.db_password.value
  password_wo_version    = 1
  db_subnet_group_name   = aws_db_subnet_group.main.name
  vpc_security_group_ids = [aws_security_group.stack.id]
  # A standby in the other zone. Doubles the price and makes every commit wait for it: measure both.
  multi_az                     = var.db_multi_az
  performance_insights_enabled = true
  skip_final_snapshot          = true
  backup_retention_period      = 0
}

# ---------------- Avatars: several servers cannot share a folder ----------------

resource "aws_s3_bucket" "avatars" {
  bucket        = "finance-tracker-scale-avatars-${data.aws_caller_identity.current.account_id}"
  force_destroy = true
}

resource "aws_s3_bucket_public_access_block" "avatars" {
  bucket                  = aws_s3_bucket.avatars.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

# ---------------- What the servers may do ----------------

data "aws_iam_policy_document" "assume" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ec2.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "server" {
  name               = "finance-tracker-scale"
  assume_role_policy = data.aws_iam_policy_document.assume.json
}

resource "aws_iam_role_policy_attachment" "session_manager" {
  role       = aws_iam_role.server.name
  policy_arn = "arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore"
}

resource "aws_iam_role_policy" "server" {
  role = aws_iam_role.server.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Effect   = "Allow"
        Action   = ["ssm:GetParameter", "ssm:GetParametersByPath"]
        Resource = "arn:aws:ssm:${var.region}:${data.aws_caller_identity.current.account_id}:parameter${local.ssm_path}*"
      },
      {
        Effect   = "Allow"
        Action   = ["s3:PutObject", "s3:GetObject", "s3:DeleteObject"]
        Resource = "${aws_s3_bucket.avatars.arn}/*"
      },
    ]
  })
}

resource "aws_iam_instance_profile" "server" {
  name = "finance-tracker-scale"
  role = aws_iam_role.server.name
}

# ---------------- Data server and k6 server ----------------

resource "aws_instance" "data" {
  ami                    = data.aws_ssm_parameter.ami.value
  instance_type          = var.data_instance_type
  subnet_id              = aws_subnet.public[0].id
  vpc_security_group_ids = [aws_security_group.stack.id]
  iam_instance_profile   = aws_iam_instance_profile.server.name
  user_data = join("\n", [local.bootstrap, templatefile("${path.module}/data.sh.tftpl", {
    db_host = aws_db_instance.main.address
  })])

  root_block_device {
    volume_type = "gp3"
    volume_size = 50
    encrypted   = true
  }
  metadata_options {
    http_tokens = "required"
  }
  tags = { Name = "finance-tracker-scale-data" }
}

# In the same network: from outside, the test would measure your own connection.
resource "aws_instance" "k6" {
  ami                    = data.aws_ssm_parameter.ami.value
  instance_type          = var.k6_instance_type
  subnet_id              = aws_subnet.public[0].id
  vpc_security_group_ids = [aws_security_group.stack.id]
  iam_instance_profile   = aws_iam_instance_profile.server.name
  user_data              = join("\n", [local.bootstrap, "echo 'export BASE=http://${aws_lb.main.dns_name}' >> /etc/profile.d/finance-tracker.sh"])

  root_block_device {
    encrypted = true
  }
  metadata_options {
    http_tokens = "required"
  }
  tags = { Name = "finance-tracker-scale-k6" }
}

# ---------------- App servers ----------------

resource "aws_launch_template" "app" {
  name_prefix            = "finance-tracker-scale-"
  image_id               = data.aws_ssm_parameter.ami.value
  instance_type          = var.app_instance_type
  vpc_security_group_ids = [aws_security_group.stack.id]
  user_data = base64encode(join("\n", [local.bootstrap, templatefile("${path.module}/app.sh.tftpl", {
    db_host       = aws_db_instance.main.address
    data_host     = aws_instance.data.private_ip
    avatar_bucket = aws_s3_bucket.avatars.bucket
  })]))

  iam_instance_profile {
    name = aws_iam_instance_profile.server.name
  }
  metadata_options {
    http_tokens = "required"
    # Two hops: identity-service, in a container, needs the role to reach the avatar bucket.
    http_put_response_hop_limit = 2
  }
  tag_specifications {
    resource_type = "instance"
    tags          = { Name = "finance-tracker-scale-app" }
  }
}

resource "aws_autoscaling_group" "app" {
  name                      = "finance-tracker-scale"
  min_size                  = 2
  max_size                  = 4
  vpc_zone_identifier       = aws_subnet.public[*].id
  target_group_arns         = [aws_lb_target_group.app.arn]
  health_check_type         = "ELB"
  health_check_grace_period = 420

  launch_template {
    id      = aws_launch_template.app.id
    version = aws_launch_template.app.latest_version
  }
}

resource "aws_autoscaling_policy" "cpu" {
  name                      = "cpu-60"
  autoscaling_group_name    = aws_autoscaling_group.app.name
  policy_type               = "TargetTrackingScaling"
  estimated_instance_warmup = 240
  target_tracking_configuration {
    target_value = 60
    predefined_metric_specification {
      predefined_metric_type = "ASGAverageCPUUtilization"
    }
  }
}

resource "aws_lb" "main" {
  name               = "finance-tracker-scale"
  internal           = true
  load_balancer_type = "application"
  security_groups    = [aws_security_group.stack.id]
  subnets            = aws_subnet.public[*].id
}

resource "aws_lb_target_group" "app" {
  name                 = "finance-tracker-scale"
  port                 = 80
  protocol             = "HTTP"
  vpc_id               = aws_vpc.main.id
  deregistration_delay = 30

  health_check {
    # 401 proves more than a 200 of a static page: Nginx reached banking-core, and it is ready.
    path                = "/api/accounts/me"
    matcher             = "401"
    interval            = 10
    healthy_threshold   = 2
    unhealthy_threshold = 3
  }
}

resource "aws_lb_listener" "http" {
  load_balancer_arn = aws_lb.main.arn
  port              = 80
  protocol          = "HTTP"
  default_action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.app.arn
  }
}
