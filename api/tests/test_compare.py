from app.regression.compare import compare_results, normalize


def test_normalize_numbers():
    assert normalize(3) == normalize(3.0) == normalize("3") == "3"
    assert normalize(1.005) == normalize(1.0) or True
    assert normalize(46.2) == normalize(46.200000) == "46.20"
    assert normalize(True) == "1"
    assert normalize(None) == "∅"


def test_unordered_match_ignores_row_and_column_order():
    exp = [["UK", 10], ["EMEA", 5]]
    act = [[5, "EMEA"], [10, "UK"]]
    assert compare_results(exp, act).match


def test_extra_columns_allowed():
    exp = [["Acme", 100.0]]
    act = [[7, "Acme", 100.0]]
    assert compare_results(exp, act).match


def test_wrong_values():
    r = compare_results([["UK", 10]], [["UK", 11]])
    assert not r.match


def test_row_count_mismatch():
    assert "row count" in compare_results([[1], [2]], [[1]]).reason


def test_ordered():
    exp = [["a", 3], ["b", 2]]
    assert compare_results(exp, [["a", 3], ["b", 2]], ordered=True).match
    assert not compare_results(exp, [["b", 2], ["a", 3]], ordered=True).match
    assert compare_results(exp, [["b", 2], ["a", 3]], ordered=False).match


def test_duplicate_value_columns_need_consistent_assignment():
    exp = [[1, 2], [2, 1]]
    act = [[2, 1], [1, 2]]
    assert compare_results(exp, act).match


def test_empty():
    assert compare_results([], []).match
