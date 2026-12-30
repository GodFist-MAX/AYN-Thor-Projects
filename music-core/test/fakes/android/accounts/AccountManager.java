package android.accounts;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;

import java.util.List;

/** Tests make a subclass that answers like Google's account service would. */
public abstract class AccountManager {
    public static final String KEY_ACCOUNT_NAME = "authAccount", KEY_AUTHTOKEN = "authtoken", KEY_INTENT = "intent";

    public static AccountManager get(Context context) {
        return (AccountManager) context.getSystemService(Context.ACCOUNT_SERVICE);
    }

    public static Intent newChooseAccountIntent(Account selected, List<Account> allowed, String[] types, String description,
                                                String tokenType, String[] features, Bundle options) {
        return new Intent("choose").putExtra("types", String.join(",", types));
    }

    public abstract AccountManagerFuture<Bundle> getAuthToken(Account account, String type, Bundle options, Activity activity,
                                                              AccountManagerCallback<Bundle> callback, Handler handler);

    public abstract AccountManagerFuture<Bundle> getAuthToken(Account account, String type, Bundle options, boolean notifyAuthFailure,
                                                              AccountManagerCallback<Bundle> callback, Handler handler);

    public abstract void invalidateAuthToken(String accountType, String token);
}
