using System.Collections.ObjectModel;
using System.IO;
using System.IO.Compression;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;

namespace MArchix.Windows;

public sealed class FileRow
{
    public string FullPath { get; init; } = "";
    public string Name { get; init; } = "";
    public string Type { get; init; } = "";
    public string SizeText { get; init; } = "";
    public string ModifiedText { get; init; } = "";
    public bool IsDirectory { get; init; }
}

public partial class MainWindow : Window
{
    private readonly ObservableCollection<FileRow> rows = new();
    private readonly Stack<string> history = new();
    private string? clipboardPath;
    private bool clipboardIsCut;
    private string currentPath = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);

    public MainWindow()
    {
        InitializeComponent();
        FilesList.ItemsSource = rows;
        BuildDriveTree();
        Navigate(currentPath, false);
    }

    private void BuildDriveTree()
    {
        var root = LocationsTree.Items[0] as TreeViewItem;
        if (root == null) return;
        root.Items.Clear();
        foreach (var drive in DriveInfo.GetDrives())
        {
            try
            {
                var label = drive.IsReady ? drive.VolumeLabel : "Not ready";
                var title = $"{drive.Name}  {label}";
                root.Items.Add(new TreeViewItem { Header = title, Tag = drive.Name });
            }
            catch { root.Items.Add(new TreeViewItem { Header = drive.Name, Tag = drive.Name }); }
        }
    }

    private void Navigate(string path, bool remember = true)
    {
        try
        {
            var full = Path.GetFullPath(path);
            if (!Directory.Exists(full)) throw new DirectoryNotFoundException("Folder not found or access denied.");
            if (remember && currentPath != full) history.Push(currentPath);
            currentPath = full;
            PathBox.Text = full;
            rows.Clear();

            foreach (var dir in Directory.EnumerateDirectories(full).OrderBy(p => Path.GetFileName(p), StringComparer.OrdinalIgnoreCase))
            {
                try
                {
                    var info = new DirectoryInfo(dir);
                    rows.Add(new FileRow { FullPath = dir, Name = "📁 " + info.Name, Type = "Folder", SizeText = "", ModifiedText = info.LastWriteTime.ToString("yyyy-MM-dd HH:mm"), IsDirectory = true });
                }
                catch (UnauthorizedAccessException) { }
            }
            foreach (var file in Directory.EnumerateFiles(full).OrderBy(p => Path.GetFileName(p), StringComparer.OrdinalIgnoreCase))
            {
                try
                {
                    var info = new FileInfo(file);
                    rows.Add(new FileRow { FullPath = file, Name = info.Name, Type = info.Extension.Length > 0 ? info.Extension.TrimStart('.').ToUpperInvariant() : "File", SizeText = FormatSize(info.Length), ModifiedText = info.LastWriteTime.ToString("yyyy-MM-dd HH:mm") });
                }
                catch (UnauthorizedAccessException) { }
            }
            StatusText.Text = $"{rows.Count} items  •  {full}";
            UpdateDriveStatus();
        }
        catch (Exception ex) { MessageBox.Show(ex.Message, "MArchix", MessageBoxButton.OK, MessageBoxImage.Warning); }
    }

    private void UpdateDriveStatus()
    {
        try
        {
            var root = Path.GetPathRoot(currentPath);
            var drive = DriveInfo.GetDrives().FirstOrDefault(d => d.IsReady && string.Equals(d.Name, root, StringComparison.OrdinalIgnoreCase));
            DriveStatus.Text = drive == null ? "" : $"{drive.Name}  {FormatSize(drive.AvailableFreeSpace)} free of {FormatSize(drive.TotalSize)}";
        }
        catch { DriveStatus.Text = ""; }
    }

    private static string FormatSize(long size)
    {
        string[] units = ["B", "KB", "MB", "GB", "TB"];
        double value = size; int unit = 0;
        while (value >= 1024 && unit < units.Length - 1) { value /= 1024; unit++; }
        return $"{value:0.##} {units[unit]}";
    }

    private FileRow? Selected => FilesList.SelectedItem as FileRow;
    private IEnumerable<FileRow> SelectedRows => FilesList.SelectedItems.Cast<FileRow>().ToArray();

    private void OpenSelected()
    {
        if (Selected is not { } item) return;
        try
        {
            if (item.IsDirectory) Navigate(item.FullPath);
            else System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(item.FullPath) { UseShellExecute = true });
        }
        catch (Exception ex) { MessageBox.Show(ex.Message, "Cannot open", MessageBoxButton.OK, MessageBoxImage.Warning); }
    }

    private void Back_Click(object sender, RoutedEventArgs e) { if (history.Count > 0) Navigate(history.Pop(), false); }
    private void Up_Click(object sender, RoutedEventArgs e) { var parent = Directory.GetParent(currentPath); if (parent != null) Navigate(parent.FullName); }
    private void Refresh_Click(object sender, RoutedEventArgs e) { BuildDriveTree(); Navigate(currentPath, false); }
    private void Go_Click(object sender, RoutedEventArgs e) => Navigate(PathBox.Text.Trim());
    private void PathBox_KeyDown(object sender, KeyEventArgs e) { if (e.Key == Key.Enter) Navigate(PathBox.Text.Trim()); }
    private void LocationsTree_SelectedItemChanged(object sender, RoutedPropertyChangedEventArgs<object> e)
    {
        if (e.NewValue is TreeViewItem item && item.Tag is string path && path != "__DRIVES__") Navigate(path);
    }
    private void FilesList_MouseDoubleClick(object sender, MouseButtonEventArgs e) => OpenSelected();
    private void ContextOpen_Click(object sender, RoutedEventArgs e) => OpenSelected();
    private void FilesList_KeyDown(object sender, KeyEventArgs e) { if (e.Key == Key.Enter) OpenSelected(); else if (e.Key == Key.Delete) Delete_Click(sender, e); }

    private void NewFolder_Click(object sender, RoutedEventArgs e)
    {
        var name = Ask("New folder", "Folder name:");
        if (string.IsNullOrWhiteSpace(name)) return;
        try { Directory.CreateDirectory(Path.Combine(currentPath, name)); Navigate(currentPath, false); }
        catch (Exception ex) { ShowError(ex); }
    }
    private void NewFile_Click(object sender, RoutedEventArgs e)
    {
        var name = Ask("New file", "File name (include extension):");
        if (string.IsNullOrWhiteSpace(name)) return;
        try { using (File.Create(Path.Combine(currentPath, name))) { } Navigate(currentPath, false); }
        catch (Exception ex) { ShowError(ex); }
    }
    private static string? Ask(string title, string prompt)
    {
        var w = new Window { Title = title, Width = 380, Height = 150, WindowStartupLocation = WindowStartupLocation.CenterOwner, ResizeMode = ResizeMode.NoResize };
        var panel = new StackPanel { Margin = new Thickness(14) };
        panel.Children.Add(new TextBlock { Text = prompt, Margin = new Thickness(0,0,0,8) });
        var input = new TextBox { MinWidth = 300 };
        panel.Children.Add(input);
        var ok = new Button { Content = "Create", HorizontalAlignment = HorizontalAlignment.Right, IsDefault = true, Margin = new Thickness(0,10,0,0) };
        ok.Click += (_, _) => w.DialogResult = true;
        panel.Children.Add(ok); w.Content = panel;
        return w.ShowDialog() == true ? input.Text.Trim() : null;
    }
    private void Copy_Click(object sender, RoutedEventArgs e) { if (Selected != null) { clipboardPath = Selected.FullPath; clipboardIsCut = false; StatusText.Text = "Copied: " + Selected.Name; } }
    private void Cut_Click(object sender, RoutedEventArgs e) { if (Selected != null) { clipboardPath = Selected.FullPath; clipboardIsCut = true; StatusText.Text = "Cut: " + Selected.Name; } }
    private void Paste_Click(object sender, RoutedEventArgs e)
    {
        if (clipboardPath == null || (!File.Exists(clipboardPath) && !Directory.Exists(clipboardPath))) return;
        try
        {
            var name = Path.GetFileName(clipboardPath.TrimEnd(Path.DirectorySeparatorChar));
            var dest = UniquePath(Path.Combine(currentPath, name));
            if (Directory.Exists(clipboardPath))
            {
                if (clipboardIsCut) Directory.Move(clipboardPath, dest); else CopyDirectory(clipboardPath, dest);
            }
            else
            {
                if (clipboardIsCut) File.Move(clipboardPath, dest); else File.Copy(clipboardPath, dest);
            }
            if (clipboardIsCut) clipboardPath = null;
            Navigate(currentPath, false);
        }
        catch (Exception ex) { ShowError(ex); }
    }
    private static string UniquePath(string path)
    {
        if (!File.Exists(path) && !Directory.Exists(path)) return path;
        var dir = Path.GetDirectoryName(path)!; var name = Path.GetFileNameWithoutExtension(path); var ext = Path.GetExtension(path);
        for (int i = 2; ; i++) { var candidate = Path.Combine(dir, $"{name} ({i}){ext}"); if (!File.Exists(candidate) && !Directory.Exists(candidate)) return candidate; }
    }
    private static void CopyDirectory(string source, string dest)
    {
        Directory.CreateDirectory(dest);
        foreach (var file in Directory.GetFiles(source)) File.Copy(file, Path.Combine(dest, Path.GetFileName(file)));
        foreach (var dir in Directory.GetDirectories(source)) CopyDirectory(dir, Path.Combine(dest, Path.GetFileName(dir)));
    }
    private void Rename_Click(object sender, RoutedEventArgs e)
    {
        if (Selected is not { } item) return;
        var oldName = Path.GetFileName(item.FullPath.TrimEnd(Path.DirectorySeparatorChar));
        var name = Ask("Rename", "New name:");
        if (string.IsNullOrWhiteSpace(name) || name == oldName) return;
        try { var target = Path.Combine(currentPath, name); if (item.IsDirectory) Directory.Move(item.FullPath, target); else File.Move(item.FullPath, target); Navigate(currentPath, false); }
        catch (Exception ex) { ShowError(ex); }
    }
    private void Delete_Click(object sender, RoutedEventArgs e)
    {
        var selected = SelectedRows.ToArray(); if (selected.Length == 0) return;
        if (MessageBox.Show($"Permanently delete {selected.Length} item(s)?", "Confirm delete", MessageBoxButton.YesNo, MessageBoxImage.Warning) != MessageBoxResult.Yes) return;
        try { foreach (var item in selected) { if (item.IsDirectory) Directory.Delete(item.FullPath, true); else File.Delete(item.FullPath); } Navigate(currentPath, false); }
        catch (Exception ex) { ShowError(ex); }
    }
    private void Zip_Click(object sender, RoutedEventArgs e)
    {
        var selected = SelectedRows.ToArray(); if (selected.Length == 0) return;
        var suggested = Path.Combine(currentPath, "Archive.zip");
        var dlg = new Microsoft.Win32.SaveFileDialog { InitialDirectory = currentPath, FileName = "Archive.zip", Filter = "ZIP archive|*.zip" };
        if (dlg.ShowDialog() != true) return;
        try
        {
            using var zip = ZipFile.Open(dlg.FileName, ZipArchiveMode.Create);
            foreach (var item in selected)
            {
                if (item.IsDirectory) AddDirectoryToZip(zip, item.FullPath, Path.GetFileName(item.FullPath));
                else zip.CreateEntryFromFile(item.FullPath, Path.GetFileName(item.FullPath), CompressionLevel.Optimal);
            }
            Navigate(currentPath, false);
        }
        catch (Exception ex) { ShowError(ex); }
    }
    private static void AddDirectoryToZip(ZipArchive zip, string source, string entryRoot)
    {
        foreach (var file in Directory.GetFiles(source, "*", SearchOption.AllDirectories))
            zip.CreateEntryFromFile(file, Path.Combine(entryRoot, Path.GetRelativePath(source, file)).Replace('\\', '/'), CompressionLevel.Optimal);
        if (!Directory.EnumerateFileSystemEntries(source).Any()) zip.CreateEntry(entryRoot.TrimEnd('/') + "/");
    }
    private void Extract_Click(object sender, RoutedEventArgs e)
    {
        var item = Selected;
        if (item == null || !item.FullPath.EndsWith(".zip", StringComparison.OrdinalIgnoreCase)) { MessageBox.Show("Select a ZIP file first."); return; }
        try { ZipFile.ExtractToDirectory(item.FullPath, currentPath, true); Navigate(currentPath, false); }
        catch (Exception ex) { ShowError(ex); }
    }
    private static void ShowError(Exception ex) => MessageBox.Show(ex.Message, "MArchix", MessageBoxButton.OK, MessageBoxImage.Warning);
}
