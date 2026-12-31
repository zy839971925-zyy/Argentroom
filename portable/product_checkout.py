# SPDX-License-Identifier: GPL-3.0-or-later
"""The pinned QA runner sets the explicit checkout being exercised (not this QA ref)."""
import os
from pathlib import Path

PRODUCT_ROOT = Path(os.environ["ARGENTROOM_PRODUCT_ROOT"]).resolve()
