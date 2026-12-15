output "k6_instance_id" {
  description = "Connect with: aws ssm start-session --target <id>"
  value       = aws_instance.k6.id
}

output "data_instance_id" {
  value = aws_instance.data.id
}

output "load_balancer" {
  description = "Reachable from inside the network only"
  value       = aws_lb.main.dns_name
}
