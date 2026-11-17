package cn.wyu.timetable.ui;

import android.app.assist.AssistStructure;
import android.os.CancellationSignal;
import android.service.autofill.AutofillService;
import android.service.autofill.Dataset;
import android.service.autofill.FillCallback;
import android.service.autofill.FillRequest;
import android.service.autofill.FillResponse;
import android.service.autofill.SaveCallback;
import android.service.autofill.SaveRequest;
import android.text.InputType;
import android.view.autofill.AutofillValue;
import android.widget.RemoteViews;
import java.util.ArrayList;
import java.util.List;

/** 独立测试服务进程只使用系统 API，不保存数据或访问网络。 */
public final class FixtureAutofillService extends AutofillService {
    public static final String LABEL = "自动填充测试样例";
    public static final String USERNAME = "autofill-fixture";
    public static final String PASSWORD = "sample-pass-123";

    @Override @SuppressWarnings("deprecation")
    public void onFillRequest(FillRequest request, CancellationSignal cancellation, FillCallback callback) {
        AssistStructure structure = request.getFillContexts().get(request.getFillContexts().size() - 1).getStructure();
        List<AssistStructure.ViewNode> nodes = new ArrayList<>();
        for (int i = 0; i < structure.getWindowNodeCount(); i++) collect(structure.getWindowNodeAt(i).getRootViewNode(), nodes);
        AssistStructure.ViewNode username = null, password = null;
        for (AssistStructure.ViewNode node : nodes) {
            if (node.getHint() != null && "学号".equals(node.getHint().toString())) username = node;
            if ((node.getInputType() & InputType.TYPE_MASK_VARIATION) == InputType.TYPE_TEXT_VARIATION_PASSWORD) password = node;
        }
        if (username == null || password == null || username.getAutofillId() == null || password.getAutofillId() == null) {
            callback.onSuccess(null); return;
        }
        RemoteViews presentation = new RemoteViews(getPackageName(), android.R.layout.simple_list_item_1);
        presentation.setTextViewText(android.R.id.text1, LABEL);
        Dataset dataset = new Dataset.Builder(presentation)
            .setValue(username.getAutofillId(), AutofillValue.forText(USERNAME))
            .setValue(password.getAutofillId(), AutofillValue.forText(PASSWORD)).build();
        callback.onSuccess(new FillResponse.Builder().addDataset(dataset).build());
    }
    @Override public void onSaveRequest(SaveRequest request, SaveCallback callback) { callback.onSuccess(); }
    private static void collect(AssistStructure.ViewNode node, List<AssistStructure.ViewNode> nodes) {
        nodes.add(node);
        for (int i = 0; i < node.getChildCount(); i++) collect(node.getChildAt(i), nodes);
    }
}
