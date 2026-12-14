# Data sources for ml/

Every dataset used for training or evaluation is listed here with its licence, download date and file hashes (task R1 §3).
Data files themselves are git-ignored (`ml/data/`) and never committed.

## INCLUDE (AI4Bharat)

- **What:** isolated Indian Sign Language word signs, 263 signs in 15 categories, recorded with signers at St. Louis School for the Deaf, Chennai.
- **Source:** Zenodo record 4010759, https://zenodo.org/records/4010759 (API: https://zenodo.org/api/records/4010759)
- **Licence:** CC BY 4.0 (`cc-by-4.0` in the Zenodo record). Rechecked on the live record 2026-12-14. Commercial use allowed with attribution.
- **Downloaded:** 2026-12-11 to 2026-12-12, to `ml/data/include/raw/`. 46 files, 56,751,823,082 bytes (56.8 GB). Every file's MD5 matched the record.
- **Contents found:** 44 zips with 4,284 videos (3,679 `.MOV`, 605 `.MP4`), laid out as `Category/NN. Sign/clip`. The dataset README says 4,292 videos; the zips as published hold 4,284.
- **Not available:** `Train_Test_Split.zip`, named in the dataset's `download_data.sh`, is not in the Zenodo record (HTTP 404 on 2026-12-12). The authors also link a copy on Google Drive (not downloaded): https://drive.google.com/file/d/1tGjOR9xbk279ZUYnmk3BE-ktcWBdS24w/view
- **Used for R1:** 4,243 videos in numbered sign folders (`NN. Sign/`). Left out: 41 videos in `Extra/` subfolders (27, inside sign folders) and in `Seasons/Ex. Monsoon/` (14), which are not part of the numbered sign list.
- **Signer IDs:** not in the file names or the README.

### Attribution (required by CC BY 4.0)

> Advaith Sridhar, Rohith Gandhi Ganesan, Pratyush Kumar, Mitesh Khapra. 2020. *INCLUDE: A Large Scale Dataset for Indian Sign Language Recognition.* In Proceedings of the 28th ACM International Conference on Multimedia (MM '20). https://doi.org/10.1145/3394171.3413528. Data: https://zenodo.org/records/4010759, CC BY 4.0.

If a model trained on INCLUDE ships in the app, this attribution also goes on the app's About screen.

### File hashes (MD5, from the Zenodo record, verified after download)

| File | Bytes | MD5 |
|---|---:|---|
| `Adjectives_1of8.zip` | 1,303,983,457 | `aaa8281b31454aab89ea73ac2536d87f` |
| `Adjectives_2of8.zip` | 1,407,281,940 | `3ab2ac5807fe618db236b1986f61518e` |
| `Adjectives_3of8.zip` | 1,425,808,613 | `a39b68944aa8d0b64d794eb67c95d523` |
| `Adjectives_4of8.zip` | 1,214,968,173 | `62e20ec505ff28424c57cc69b26828e4` |
| `Adjectives_5of8.zip` | 1,310,663,669 | `9388d6b0a0db9b0b8b0c44d1234a437a` |
| `Adjectives_6of8.zip` | 1,247,813,680 | `5a8395d4b445dd3c98f1aab576f1be2c` |
| `Adjectives_7of8.zip` | 1,253,415,149 | `161eef14bda5b075dd821fd2dcdb300d` |
| `Adjectives_8of8.zip` | 834,989,744 | `5b0cfd4a2e686d76f691d51fc647091f` |
| `Animals_1of2.zip` | 1,819,837,734 | `280040ce500e93df1f1794ed312f0b71` |
| `Animals_2of2.zip` | 1,069,027,692 | `4e97d1f3ba6907dc38faab1ea9c7f7ac` |
| `Clothes_1of2.zip` | 1,387,609,869 | `4f7149ec93b0c2c86adea96950d23fbf` |
| `Clothes_2of2.zip` | 1,396,763,182 | `5b3a2538560c21ad5e5ae0c978f4814e` |
| `Colours_1of2.zip` | 1,268,663,334 | `097cf76e442f92a66ff71cad5738b409` |
| `Colours_2of2.zip` | 1,452,446,819 | `1ac3c8d153c0b77156dfcca9cc72747e` |
| `Days_and_Time_1of3.zip` | 1,244,115,203 | `a8b4b6b9cb0dd49baa8bd1e7c7c9f14d` |
| `Days_and_Time_2of3.zip` | 1,016,797,379 | `59f623e6b96513f2ff0d03f64611e5e0` |
| `Days_and_Time_3of3.zip` | 852,955,661 | `c452f0e3a4a8584a1cd35782d9dc0776` |
| `Electronics_1of2.zip` | 926,290,038 | `88307ac32a6656d7f20fb236deef7cb2` |
| `Electronics_2of2.zip` | 824,110,880 | `2eb262e5e543ed34c654304b78b45b49` |
| `Greetings_1of2.zip` | 1,573,733,886 | `457624ce89b2d32520d6b61bd1f113a2` |
| `Greetings_2of2.zip` | 1,208,700,458 | `2dd843662545b0ca57e79cff84562698` |
| `Home_1of4.zip` | 1,248,459,133 | `af23a9589ad569a75c54782622601393` |
| `Home_2of4.zip` | 1,338,509,691 | `05bc37979fa5226506cefbef90bede69` |
| `Home_3of4.zip` | 1,080,038,303 | `c3c5a6fd6524dca5fcfd26abcb98cdcb` |
| `Home_4of4.zip` | 873,459,938 | `6cbd32c268c94fc7143c0b710c889187` |
| `Jobs_1of2.zip` | 1,503,117,419 | `35a382630079c9d2379a39203dcff187` |
| `Jobs_2of2.zip` | 1,650,647,791 | `8793ec5786836ce89010d7367317e490` |
| `Means_of_Transportation_1of2.zip` | 1,846,003,966 | `6f4ecf8589e8953b7c5b80e839ed4f44` |
| `Means_of_Transportation_2of2.zip` | 1,606,937,936 | `ae50c82dbe19ef80ff5d4a9394ddf4db` |
| `People_1of5.zip` | 1,327,653,833 | `5edbd0af6c5464c4235a09da0ebe47e9` |
| `People_2of5.zip` | 1,251,273,463 | `037c7b5cebf482b98e166a9c2848c9ee` |
| `People_3of5.zip` | 1,586,966,004 | `bf984fa782825974b3f4667a480ecdd1` |
| `People_4of5.zip` | 1,303,778,856 | `b658bcae21a70d323e65864205551bb0` |
| `People_5of5.zip` | 1,301,122,063 | `d491f601b95f926bb5c9d3842f694a98` |
| `Places_1of4.zip` | 1,394,196,824 | `abfc39ae673772bd944b0fd043317058` |
| `Places_2of4.zip` | 1,355,857,452 | `861c2ee728a919162d8bff1e461b8699` |
| `Places_3of4.zip` | 1,466,179,266 | `69e0b24479b6c78632e75f3fa55ec380` |
| `Places_4of4.zip` | 1,058,186,818 | `579a62cb9789c753d6dfa5ae6f478ae3` |
| `Pronouns_1of2.zip` | 1,419,853,451 | `854b5510d0fd07b8c85cb4dda37492b6` |
| `Pronouns_2of2.zip` | 946,837,765 | `5fdb1cc5266be67136aca15509c978ba` |
| `README.md` | 1,608 | `93ed72d23111ea9bcca90c6d3947ab9d` |
| `Seasons_1of1.zip` | 1,251,955,665 | `56e2f91d852574c8995320d6e4d8205c` |
| `Society_1of3.zip` | 1,436,640,862 | `3908f0b3fa504fe4856abb63302ddb8e` |
| `Society_2of3.zip` | 1,358,587,307 | `5b39c99ad8a20fa1369363952f776803` |
| `Society_3of3.zip` | 1,105,579,609 | `d982c072f03e581e3c90692c17a418ac` |
| `download_data.sh` | 1,499 | `e72ee14ca0f5910fb8b198eb0a5f1da5` |
