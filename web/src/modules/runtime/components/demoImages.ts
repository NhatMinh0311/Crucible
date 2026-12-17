/**
 * Image mẫu cho phòng thử và đặt trước thử: lấy từ `VITE_RUNTIME_DEMO_IMAGES` (phân tách bằng dấu phẩy) khi build, mặc
 * định là image nền bài lab của dự án (images/README.md). runtime-api vẫn kiểm tiền tố image được phép.
 */
export const DEMO_IMAGES: string[] = (
  (import.meta.env.VITE_RUNTIME_DEMO_IMAGES as string | undefined) ?? 'ghcr.io/nhatminh0311/crucible-labs/ubuntu-nginx:1.1.0'
)
  .split(',')
  .map((s) => s.trim())
  .filter(Boolean)
