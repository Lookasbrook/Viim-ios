#!/usr/bin/env python3
"""Quick pass on already-downloaded Colab CSVs to extract exact SAAQ IND_MOTO_CYCLO,
Toronto vehtype/collision_id/hour, and Montreal SPVM all columns + refined DBSCAN hotspots."""
import json
import math
import os
import numpy as np
import pandas as pd
from sklearn.cluster import DBSCAN

OUT_DIR = "/content/viim_prevention_results"
EARTH_R_M = 6371000.0

mtl_df = pd.read_csv(os.path.join(OUT_DIR, "montreal_collisions.csv"), low_memory=False)
tor_df = pd.read_csv(os.path.join(OUT_DIR, "toronto_ksi.csv"), low_memory=False)
saaq_df = pd.read_csv(os.path.join(OUT_DIR, "saaq_quebec.csv"), low_memory=False)

# Strip whitespace/tabs/quotes on column names (SAAQ 2022 has tabs/quotes on some cols)
saaq_df.columns = [c.strip().strip('"').strip() for c in saaq_df.columns]
mtl_df.columns = [c.strip().strip('"').strip() for c in mtl_df.columns]
tor_df.columns = [c.strip().strip('"').strip() for c in tor_df.columns]

print("MTL cols:", list(mtl_df.columns))
print("TOR cols:", list(tor_df.columns))
print("SAAQ cols:", list(saaq_df.columns))
print("TOR sample vehtype:", tor_df["vehtype"].dropna().unique()[:15].tolist() if "vehtype" in tor_df else [])
print("SAAQ sample IND_MOTO_CYCLO:", saaq_df["IND_MOTO_CYCLO"].dropna().unique()[:10].tolist() if "IND_MOTO_CYCLO" in saaq_df else [])
print("SAAQ sample HR_ACCDN:", saaq_df["HR_ACCDN"].dropna().unique()[:10].tolist() if "HR_ACCDN" in saaq_df else [])
print("SAAQ sample REG_ADM:", saaq_df["REG_ADM"].dropna().unique()[:10].tolist() if "REG_ADM" in saaq_df else [])
