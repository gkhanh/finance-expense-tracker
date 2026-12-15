output "public_ip" {
  description = "Point the DNS A record of SITE_ADDRESS here"
  value       = aws_eip.server.public_ip
}

# GitHub repository variables used by .github/workflows/deploy.yml
output "EC2_INSTANCE_ID" {
  value = aws_instance.server.id
}

output "AWS_DEPLOY_ROLE" {
  value = aws_iam_role.github_deploy.arn
}

output "AWS_REGION" {
  value = var.region
}

output "BACKUP_BUCKET" {
  description = "Store it in SSM as /finance-tracker/prod/BACKUP_BUCKET"
  value       = aws_s3_bucket.backups.bucket
}
