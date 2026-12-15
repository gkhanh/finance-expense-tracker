variable "region" {
  type    = string
  default = "eu-central-1"
}

variable "github_repository" {
  description = "owner/name; its images must be public packages, as for the single server"
  type        = string
}

variable "commit" {
  description = "Full commit id. The deploy workflow must have built its images"
  type        = string
  validation {
    condition     = can(regex("^[0-9a-f]{40}$", var.commit))
    error_message = "Use the full 40-character commit id."
  }
}

variable "app_instance_type" {
  type    = string
  default = "c7i.xlarge"
}

variable "data_instance_type" {
  type    = string
  default = "m7i.large"
}

variable "k6_instance_type" {
  type    = string
  default = "c7i.xlarge"
}

variable "db_instance_class" {
  type    = string
  default = "db.m7g.xlarge"
}

variable "db_multi_az" {
  type    = bool
  default = false
}
