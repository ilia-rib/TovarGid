"""Выполняет один граф LiteRT на процессоре ПК: run_graph.py модель выход.bin вход0.bin вход1.bin ..."""
import sys

import numpy as np
from ai_edge_litert.interpreter import Interpreter

graph = Interpreter(sys.argv[1], num_threads=4)
runner = graph.get_signature_runner()
details = runner.get_input_details()
inputs = {k: np.fromfile(p, "<f4").reshape(details[k]["shape"]) for k, p in zip(sorted(details), sys.argv[3:])}
outputs = runner(**inputs)
for i, key in enumerate(sorted(outputs)):
    outputs[key].astype("<f4").tofile(f"{sys.argv[2]}.{i}")
