"""Turns a sound produced by CosyVoice into a WAV file, with no extra library."""

import io
import struct
import wave


def _floats(samples):
    """Puts the sound into a simple list of numbers, whatever format the model provided."""
    if isinstance(samples, dict):
        samples = samples["tts_speech"]
    if hasattr(samples, "detach"):
        samples = samples.detach()
        if hasattr(samples, "cpu"):
            samples = samples.cpu()
        if hasattr(samples, "float"):
            samples = samples.float()
        if hasattr(samples, "numpy"):
            samples = samples.numpy().reshape(-1).tolist()
            return samples
    if hasattr(samples, "reshape"):
        return samples.reshape(-1).tolist()
    return list(samples)


def wav_bytes(samples, sample_rate: int) -> bytes:
    """Writes those numbers into a WAV file, at the given sample rate."""
    pcm = bytearray()
    for value in _floats(samples):
        clipped = max(-1.0, min(1.0, float(value)))
        pcm += struct.pack("<h", int(clipped * 32767))
    buf = io.BytesIO()
    with wave.open(buf, "wb") as handle:
        handle.setnchannels(1)
        handle.setsampwidth(2)
        handle.setframerate(int(sample_rate))
        handle.writeframes(bytes(pcm))
    return buf.getvalue()
