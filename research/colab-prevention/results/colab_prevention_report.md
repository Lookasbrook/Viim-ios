{
  "nbformat": 4,
  "nbformat_minor": 5,
  "metadata": {
    "jupytext": {
      "notebook_metadata_filter": "-all",
      "cell_metadata_filter": "-all",
      "text_representation": {
        "extension": ".md",
        "format_name": "markdown"
      }
    },
    "kernelspec": {
      "name": "python3",
      "language": "python",
      "display_name": "Python 3 (ipykernel)"
    }
  },
  "cells": [
    {
      "id": "b7d20d21",
      "cell_type": "markdown",
      "source": "# Viim Colab Road-Safety & Collision Analysis Report (Finalized)\n- Montreal SPVM (218,261 geocoded): Moto severe/fatal = 4.25% vs Car-only = 0.79% (5.37x)\n- SAAQ Quebec (108,186 provincial crashes, 8,672 Capitale-Nationale): Moto severe/fatal = 9.65% vs Car = 1.00% (9.67x) | Moto fatal = 9.65% vs Car = 1.00% (9.67x)\n- Toronto KSI (7,699 unique KSI events): Moto fatal = 99.89%, Aggressive = 41.6%, Red-light = 6.2%, Dark/twilight = 42.2%\n- Peak hours Moto: [17, 16, 15, 18, 19] | Peak hours Voiture: [16, 15, 17, 14, 18]\n- Top Montreal DBSCAN clusters:\n  - Sherbrooke / De La Montagne (45.503722, -73.571993) n=1128 moto=74\n  - St Denis (45.526164, -73.586415) n=390 moto=26\n  - Sherbrooke (45.531418, -73.562459) n=356 moto=27\n  - Cote Des Neiges (45.499956, -73.630167) n=304 moto=15\n  - Berri / St Hubert (45.513937, -73.557664) n=290 moto=23\n- Top Toronto DBSCAN clusters:\n  - Queen St W / University Ave (43.649555, -79.386529) n=53 moto=6\n  - Lake Shore Blvd W / Jameson Ave (43.633428, -79.435584) n=31 moto=5\n  - Lawrence Ave E (43.767975, -79.188299) n=19 moto=1\n  - Dundas St W / Bloor St W (43.656579, -79.452493) n=19 moto=1\n  - Mccowan Rd / Ellesmere Rd (43.772167, -79.251366) n=15 moto=2",
      "metadata": {}
    }
  ]
}