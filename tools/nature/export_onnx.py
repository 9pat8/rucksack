"""Export the BioCLIP 2 image encoder to ONNX and quantize weights to int8."""
import torch, open_clip, onnx
from onnxruntime.quantization import quantize_dynamic, QuantType

torch.set_num_threads(2)
model, _, _ = open_clip.create_model_and_transforms("local-dir:/home/claude/nature/bioclip2")
model.eval()


class Enc(torch.nn.Module):
    def __init__(self, v):
        super().__init__()
        self.v = v

    def forward(self, x):
        f = self.v(x)
        return f / f.norm(dim=-1, keepdim=True)


enc = Enc(model.visual).eval()
x = torch.randn(1, 3, 224, 224)
torch.onnx.export(enc, (x,), "vision_fp32.onnx", input_names=["pixels"], output_names=["embedding"],
                  opset_version=17, dynamo=False, external_data=True)
m = onnx.load("vision_fp32.onnx")
onnx.save(m, "vision_fp32_single.onnx", save_as_external_data=True, all_tensors_to_one_file=True,
          location="vision_fp32.data")
quantize_dynamic("vision_fp32_single.onnx", "vision_int8.onnx", weight_type=QuantType.QInt8,
                 op_types_to_quantize=["MatMul", "Gemm"], per_channel=True)
print("ok")
