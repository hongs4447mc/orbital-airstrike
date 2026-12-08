package eastsmp.orbitalairstrike.client;

import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.gui.widget.TextWidget;
import net.minecraft.text.Text;

/** Small screen: give a name and paste a /orbitalairstrike give command, press "Save" to add it to the tab. */
public class AirstrikePasteScreen extends Screen {
    private final Screen parent;
    private TextFieldWidget nameField;
    private TextFieldWidget field;

    public AirstrikePasteScreen(Screen parent) {
        super(Text.literal("Orbital Airstrike Cannon: save a command"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int w = Math.min(420, this.width - 40);
        TextWidget title = new TextWidget(this.getTitle(), this.textRenderer);
        title.setPosition((this.width - title.getWidth()) / 2, this.height / 2 - 58);
        this.addDrawableChild(title);

        nameField = new TextFieldWidget(this.textRenderer, (this.width - w) / 2, this.height / 2 - 36, w, 20, Text.literal("name"));
        nameField.setMaxLength(32);
        nameField.setPlaceholder(Text.literal("Name (e.g. Villager strike)"));
        this.addDrawableChild(nameField);

        field = new TextFieldWidget(this.textRenderer, (this.width - w) / 2, this.height / 2 - 12, w, 20, Text.literal("command"));
        field.setMaxLength(512);
        field.setPlaceholder(Text.literal("/orbitalairstrike give 1 20 6 40 minecraft:villager minecraft:wind_charged 60 0"));
        this.addDrawableChild(field);
        this.setInitialFocus(nameField);

        this.addDrawableChild(ButtonWidget.builder(Text.literal("Save"), b -> submit())
                .dimensions(this.width / 2 - 102, this.height / 2 + 18, 100, 20).build());
        this.addDrawableChild(ButtonWidget.builder(Text.literal("Cancel"), b -> this.close())
                .dimensions(this.width / 2 + 2, this.height / 2 + 18, 100, 20).build());
    }

    private void submit() {
        String text = field.getText().trim();
        if (text.isEmpty()) { this.close(); return; }
        String name = nameField.getText().trim();
        if (name.isEmpty()) name = "Airstrike " + (SavedAirstrikes.all().size() + 1);
        SavedAirstrikes.add(name, text);
        this.close();
    }

    @Override
    public void close() {
        if (this.client != null) this.client.setScreen(parent);
    }
}
