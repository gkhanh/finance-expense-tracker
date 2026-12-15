variable "region" {
  description = "AWS region"
  type        = string
  default     = "eu-central-1"
}

variable "instance_type" {
  description = "All services, Postgres, Kafka and Redis need about 3 GB; t3.medium has 4 GB plus swap"
  type        = string
  default     = "t3.medium"
}

variable "github_repository" {
  description = "owner/name of the repository whose workflow may deploy"
  type        = string
}
